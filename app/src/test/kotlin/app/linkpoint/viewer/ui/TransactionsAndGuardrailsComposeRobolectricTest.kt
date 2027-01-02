package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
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
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.SpendCategory
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.BalanceRunwayForecast
import app.linkpoint.viewer.data.BalanceRunwayStatus
import app.linkpoint.viewer.data.CategorySpendTotal
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.LindenSpendGuardrailEvaluator
import app.linkpoint.viewer.data.MonthlyBudgetCycle
import app.linkpoint.viewer.data.SpendGuardrailMode
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class TransactionsAndGuardrailsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun transactionsScreenScrollsUnifiedLazyColumnOnCompactPortraitViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val stateField = app.host.session.javaClass.getDeclaredField("_state").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateField.get(app.host.session) as MutableStateFlow<ConnectionState>
        val originalState = stateFlow.value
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
        try {
            stateFlow.value = ConnectionState.CONNECTED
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
            composeRule.waitForIdle()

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
            val _ = composeRule.onNodeWithTag("transactions_top_recipients_card").performScrollTo()
            val _ = composeRule.onNodeWithTag("transactions_top_recipients_card").assertIsDisplayed()
            val _ = list.performScrollToNode(hasTestTag("transactions_notice_row_8"))
            val _ = composeRule.onNodeWithTag("transactions_notice_row_8").assertIsDisplayed()
        } finally {
            stateFlow.value = originalState
        }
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
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun transactionsHeroRowsStayUntruncatedScrollableAndAboveFoldAcrossDensitiesOn360dpPhone() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val accountKey = app.host.activeAccountKey()
        val now = System.currentTimeMillis()
        val notices = (1L..4L).map { id ->
            PaymentNotice(
                id = id,
                targetId = UUID.randomUUID(),
                targetName = "Merchant $id",
                amount = 200 * id.toInt(),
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

        val activeDensity = mutableStateOf(DensityProfile.COMPACT)
        composeRule.setContent {
            val profile = activeDensity.value
            val layoutPack = LayoutPacks.ALL.first { it.densityProfile == profile }
            key(profile) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = layoutPack,
                ) {
                    Box(modifier = Modifier.size(width = 360.dp, height = 600.dp)) {
                        TransactionsScreen(host = app.host)
                    }
                }
            }
        }

        val overflowActionTags = listOf(
            "transactions_buy_linden_button",
            "transactions_web_history_button",
            "transactions_export_csv_button",
        )
        val windowTags = listOf(
            "transactions_window_session",
            "transactions_window_today",
            "transactions_window_7d",
            "transactions_window_30d",
            "transactions_window_all",
        )
        val horizontalScrollMatcher =
            SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)

        for (profile in DensityProfile.entries) {
            composeRule.runOnIdle {
                activeDensity.value = profile
            }
            composeRule.waitForIdle()

            val _ = composeRule
                .onNodeWithTag("transactions_primary_actions")
                .assertIsDisplayed()
            val _ = composeRule
                .onNodeWithTag("transactions_time_window_chips")
                .assertIsDisplayed()
                .assert(horizontalScrollMatcher)
            // Keep hero compact so Insights toggle and over-budget pill remain above the fold.
            val _ = composeRule.onNodeWithTag("transactions_insights_toggle").assertIsDisplayed()
            val _ = composeRule
                .onNodeWithTag("transactions_budget_alert_pill", useUnmergedTree = true)
                .assertIsDisplayed()

            val sendNode = composeRule.onNodeWithTag("transactions_send_linden_button")
            val _ = sendNode.assertIsDisplayed()
            val _ = sendNode.assertHeightIsAtLeast(48.dp)
            assertSingleLineUntruncatedLabel("transactions_send_linden_button ($profile)", sendNode)

            val windowChipsRow = composeRule.onNodeWithTag("transactions_time_window_chips")
            for (tag in windowTags) {
                val _ = windowChipsRow.performScrollToNode(hasTestTag(tag))
                val node = composeRule.onNodeWithTag(tag)
                val _ = node.assertIsDisplayed()
                val _ = node.assertHeightIsAtLeast(48.dp)
                assertSingleLineUntruncatedLabel("$tag ($profile)", node)
            }

            // Right-side chip remains reachable via horizontal scroll and selectable.
            val _ = windowChipsRow.performScrollToNode(hasTestTag("transactions_window_30d"))
            val chip30d = composeRule.onNodeWithTag("transactions_window_30d")
            val _ = chip30d.performClick()
            composeRule.waitForIdle()
            val _ = composeRule
                .onNode(hasText("30-Day Inflow") and hasAnyAncestor(hasTestTag("transactions_session_inflow_card")))
                .assertIsDisplayed()

            // Secondary actions (Buy L$, Export CSV) collapse into a 48dp overflow menu on compact 360dp phones.
            val moreBtn = composeRule.onNodeWithTag("transactions_actions_more_button")
            val _ = moreBtn.assertIsDisplayed()
            val _ = moreBtn.assertWidthIsAtLeast(48.dp)
            val _ = moreBtn.assertHeightIsAtLeast(48.dp)
            val _ = moreBtn.performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("transactions_actions_more_menu").assertIsDisplayed()
            for (tag in overflowActionTags) {
                val node = composeRule.onNodeWithTag(tag)
                val _ = node.assertIsDisplayed()
                val _ = node.assertHeightIsAtLeast(48.dp)
                assertSingleLineUntruncatedLabel("$tag ($profile)", node)
            }
        }
    }

    private fun assertSingleLineUntruncatedLabel(
        label: String,
        node: SemanticsNodeInteraction,
    ) {
        val results = mutableListOf<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
        val invoked = action?.invoke(results) == true
        assertTrue("Expected GetTextLayoutResult action on $label", invoked)
        assertTrue("Expected TextLayoutResult on $label", results.isNotEmpty())
        val layout = results.first()
        val renderedLineWidth = layout.getLineRight(0) - layout.getLineLeft(0)
        assertEquals("Expected $label to render on a single line", 1, layout.lineCount)
        assertTrue(
            "Expected $label to measure positive line width (was $renderedLineWidth)",
            renderedLineWidth > 0f,
        )
        assertTrue(
            "Expected $label rendered line width ($renderedLineWidth) to fit within layout width " +
                "(${layout.size.width}) for '${layout.layoutInput.text}'",
            renderedLineWidth <= layout.size.width.toFloat() + 0.5f,
        )
        assertFalse(
            "Expected $label not to overflow height (didOverflowHeight=${layout.didOverflowHeight}, size=${layout.size})",
            layout.didOverflowHeight,
        )
        assertFalse(
            "Expected $label not to be ellipsized",
            layout.isLineEllipsized(0),
        )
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
    fun transactionLedgerCardsRenderDirectionalBadgesUsdEstimatesAndResidentGatedActions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val accountKey = app.host.activeAccountKey()
        val now = System.currentTimeMillis()
        val aliceId = UUID.randomUUID()
        val vendorId = UUID.randomUUID()
        val notices = listOf(
            PaymentNotice(
                id = 101L,
                targetId = aliceId,
                targetName = "Alice Builder",
                amount = 1000,
                direction = PaymentDirection.INCOMING,
                isResident = true,
                status = PaymentStatus.RECEIVED,
                timestampMs = now - 1_000L,
            ),
            PaymentNotice(
                id = 102L,
                targetId = vendorId,
                targetName = "Mesh Vendor Box",
                ownerName = "Bob Shopkeeper",
                amount = 250,
                direction = PaymentDirection.OUTGOING,
                isResident = false,
                status = PaymentStatus.CONFIRMED,
                timestampMs = now - 2_000L,
            ),
            PaymentNotice(
                id = 103L,
                targetId = null,
                targetName = "Grid Stipend",
                amount = 300,
                direction = PaymentDirection.SYSTEM,
                isResident = false,
                status = PaymentStatus.CONFIRMED,
                timestampMs = now - 3_000L,
            ),
            PaymentNotice(
                id = 104L,
                targetId = null,
                targetName = "Unresolved Resident",
                amount = 50,
                direction = PaymentDirection.OUTGOING,
                isResident = true,
                status = PaymentStatus.FAILED,
                timestampMs = now - 4_000L,
            ),
        )
        app.host.lindenLedger.onSessionNoticesChanged(accountKey, notices)
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_TRANSACTIONS, "all")
        app.host.dismissProfile()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 400.dp, height = 760.dp)) {
                    TransactionsScreen(host = app.host)
                }
            }
        }

        val list = composeRule.onNodeWithTag("transactions_notices_list")

        val _ = list.performScrollToNode(hasTestTag("transactions_notice_row_101"))
        val _ = composeRule.onNodeWithTag("transactions_notice_badge_incoming_101", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("transactions_notice_usd_101", useUnmergedTree = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("transactions_view_receipt_button_101").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_profile_button_101").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_profile_button_101").performClick()
        composeRule.waitForIdle()
        assertEquals(aliceId to "Alice Builder", app.host.profileTarget.value)

        val _ = list.performScrollToNode(hasTestTag("transactions_notice_row_102"))
        val _ = composeRule.onNodeWithTag("transactions_notice_badge_outgoing_102", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("transactions_notice_usd_102", useUnmergedTree = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("transactions_view_receipt_button_102").assertIsDisplayed()
        composeRule.onNodeWithTag("transactions_profile_button_102").assertDoesNotExist()

        val _ = list.performScrollToNode(hasTestTag("transactions_notice_row_103"))
        val _ = composeRule.onNodeWithTag("transactions_notice_badge_system_103", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("transactions_profile_button_103").assertDoesNotExist()

        val _ = list.performScrollToNode(hasTestTag("transactions_notice_row_104"))
        val _ = composeRule.onNodeWithTag("transactions_notice_badge_failed_104", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("transactions_profile_button_104").assertDoesNotExist()
    }

    @Test
    fun receiptDialogShowsViewProfileOnlyForResidentWithTargetIdAndOpensProfile() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val accountKey = app.host.activeAccountKey()
        val now = System.currentTimeMillis()
        val aliceId = UUID.randomUUID()
        val notices = listOf(
            PaymentNotice(
                id = 201L,
                targetId = aliceId,
                targetName = "Alice Builder",
                amount = 500,
                direction = PaymentDirection.INCOMING,
                isResident = true,
                status = PaymentStatus.RECEIVED,
                timestampMs = now - 1_000L,
            ),
            PaymentNotice(
                id = 202L,
                targetId = UUID.randomUUID(),
                targetName = "Vendor Prim",
                amount = 120,
                direction = PaymentDirection.OUTGOING,
                isResident = false,
                status = PaymentStatus.CONFIRMED,
                timestampMs = now - 2_000L,
            ),
        )
        app.host.lindenLedger.onSessionNoticesChanged(accountKey, notices)
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_TRANSACTIONS, "all")
        app.host.dismissProfile()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 400.dp, height = 760.dp)) {
                    TransactionsScreen(host = app.host)
                }
            }
        }

        val list = composeRule.onNodeWithTag("transactions_notices_list")
        val _ = list.performScrollToNode(hasTestTag("transactions_notice_row_201"))
        val _ = composeRule.onNodeWithTag("transactions_view_receipt_button_201").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("transactions_copy_receipt_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_receipt_view_profile_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_receipt_view_profile_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("transactions_copy_receipt_button").assertDoesNotExist()
        assertEquals(aliceId to "Alice Builder", app.host.profileTarget.value)

        val _ = list.performScrollToNode(hasTestTag("transactions_notice_row_202"))
        val _ = composeRule.onNodeWithTag("transactions_view_receipt_button_202").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("transactions_copy_receipt_button").assertIsDisplayed()
        composeRule.onNodeWithTag("transactions_receipt_view_profile_button").assertDoesNotExist()
    }

    @Test
    fun transactionsHeroCardShowsPortalDisclosureWithoutUsdEstimateAndScrollsWindowChipsOnCompactViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val accountKey = app.host.activeAccountKey()
        val now = System.currentTimeMillis()
        val balanceField = app.host.session.javaClass.getDeclaredField("_balance").apply {
            isAccessible = true
        }
        val stateField = app.host.session.javaClass.getDeclaredField("_state").apply {
            isAccessible = true
        }

        @Suppress("UNCHECKED_CAST")
        val balanceFlow = balanceField.get(app.host.session) as MutableStateFlow<Int?>

        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateField.get(app.host.session) as MutableStateFlow<ConnectionState>
        val originalBalance = balanceFlow.value
        val originalState = stateFlow.value
        balanceFlow.value = 2485
        stateFlow.value = ConnectionState.CONNECTED
        try {
            app.host.lindenLedger.onSessionNoticesChanged(
                accountKey,
                listOf(
                    PaymentNotice(
                        id = 301L,
                        targetId = UUID.randomUUID(),
                        targetName = "Compact Viewport Test",
                        amount = 600,
                        direction = PaymentDirection.OUTGOING,
                        isResident = true,
                        status = PaymentStatus.CONFIRMED,
                        timestampMs = now - 1_000L,
                    ),
                ),
            )
            app.host.lindenLedger.updateSpendGuardrails(
                accountKey,
                LindenSpendGuardrailConfig(
                    dailyCapLinden = 500,
                    singlePaymentThresholdLinden = 250,
                    mode = SpendGuardrailMode.SOFT_WARNING,
                ),
            )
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
            composeRule.onNodeWithTag("transactions_balance_usd_estimate").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("transactions_portal_disclosure").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("transactions_send_linden_button").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("transactions_insights_toggle").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("transactions_budget_alert_pill", useUnmergedTree = true).assertIsDisplayed()

            val _ = composeRule.onNodeWithTag("transactions_window_session").assertExists()
            val _ = composeRule.onNodeWithTag("transactions_window_today").assertExists()
            val _ = composeRule.onNodeWithTag("transactions_window_7d").assertExists()
            val _ = composeRule.onNodeWithTag("transactions_window_30d").assertExists()
            val allChip = composeRule.onNodeWithTag("transactions_window_all")
            val _ = allChip.performScrollTo()
            val _ = allChip.assertIsDisplayed()
            val _ = allChip.performClick()
            composeRule.waitForIdle()
        } finally {
            balanceFlow.value = originalBalance
            stateFlow.value = originalState
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun transactionsInsightsSectionSwitchesBetweenInflowOutflowAndNetModesWithTopPayersAndActions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val accountKey = app.host.activeAccountKey()
        val now = System.currentTimeMillis()
        val notices = listOf(
            PaymentNotice(
                id = 501L,
                targetId = UUID.randomUUID(),
                targetName = "Top.Buyer",
                amount = 1200,
                direction = PaymentDirection.INCOMING,
                isResident = true,
                status = PaymentStatus.RECEIVED,
                description = "Mesh Pack",
                timestampMs = now - 1_000L,
            ),
            PaymentNotice(
                id = 502L,
                targetId = UUID.randomUUID(),
                targetName = "Top.Vendor",
                amount = 450,
                direction = PaymentDirection.OUTGOING,
                isResident = false,
                status = PaymentStatus.CONFIRMED,
                description = "Textures",
                timestampMs = now - 2_000L,
            ),
        )
        app.host.lindenLedger.onSessionNoticesChanged(accountKey, notices)
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_TRANSACTIONS, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 400.dp, height = 800.dp)) {
                    TransactionsScreen(host = app.host)
                }
            }
        }
        composeRule.waitForIdle()

        val list = composeRule.onNodeWithTag("transactions_notices_list")
        val _ = list.performScrollToNode(hasTestTag("transactions_insights_toggle"))
        val _ = composeRule.onNodeWithTag("transactions_insights_toggle").performClick()
        composeRule.waitForIdle()

        // Default Net mode shows mode selector, Top Payers, Top Recipients, Copy Summary, and Export CSV.
        val _ = list.performScrollToNode(hasTestTag("transactions_insights_mode_toggle"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("transactions_insights_mode_inflow").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_insights_mode_outflow").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_insights_mode_net").assertIsDisplayed()
        val _ = list.performScrollToNode(hasTestTag("transactions_top_payers_card"))
        val _ = composeRule.onNodeWithTag("transactions_top_payers_card").assertIsDisplayed()
        val _ = list.performScrollToNode(hasTestTag("transactions_copy_summary_button"))
        val _ = composeRule.onNodeWithTag("transactions_copy_summary_button").assertIsDisplayed().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("transactions_insights_export_csv_button").assertIsDisplayed().assertIsEnabled()

        // Switch to Inflow mode: shows 30d net line and Top Payers, hides Top Recipients.
        val _ = list.performScrollToNode(hasTestTag("transactions_insights_mode_inflow"))
        val _ = composeRule.onNodeWithTag("transactions_insights_mode_inflow").performClick()
        composeRule.waitForIdle()
        val _ = list.performScrollToNode(hasTestTag("transactions_30d_net_summary_line"))
        val _ = composeRule.onNodeWithTag("transactions_30d_net_summary_line").assertIsDisplayed()
        val _ = list.performScrollToNode(hasTestTag("transactions_top_payers_card"))
        val _ = composeRule.onNodeWithTag("transactions_top_payers_card").assertIsDisplayed()
        composeRule.onNodeWithTag("transactions_top_recipients_card").assertDoesNotExist()

        // Switch to Outflow mode: shows Top Recipients, hides Top Payers.
        val _ = list.performScrollToNode(hasTestTag("transactions_insights_mode_outflow"))
        val _ = composeRule.onNodeWithTag("transactions_insights_mode_outflow").performClick()
        composeRule.waitForIdle()
        val _ = list.performScrollToNode(hasTestTag("transactions_top_recipients_card"))
        val _ = composeRule.onNodeWithTag("transactions_top_recipients_card").assertIsDisplayed()
        composeRule.onNodeWithTag("transactions_top_payers_card").assertDoesNotExist()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun transactionsInsightsSectionRendersStatusBadgeAndFlattenedSubsectionsInTerminalStandardMode() {
        assertTerminalTransactionsInsightsSection(highContrast = false)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun transactionsInsightsSectionRendersStatusBadgeAndFlattenedSubsectionsInTerminalHighContrastMode() {
        assertTerminalTransactionsInsightsSection(highContrast = true)
    }

    private fun assertTerminalTransactionsInsightsSection(highContrast: Boolean) {
        val expanded = mutableStateOf(false)
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.TERMINAL,
                highContrastOverride = highContrast,
            ) {
                Box(modifier = Modifier.width(360.dp)) {
                    TransactionsInsightsSection(
                        expanded = expanded.value,
                        onToggleExpanded = { expanded.value = !expanded.value },
                        todayInflow = 1200,
                        sevenDayInflow = 4500,
                        thirtyDayInflow = 9800,
                        todayOutflow = 1_250_500,
                        sevenDayOutflow = 1_251_500,
                        thirtyDayOutflow = 1_253_200,
                        dailyCapLinden = 500,
                        topPayers = listOf(TopPayerTotal(name = "Alice Vance", totalInflow = 1200, count = 2)),
                        topRecipients = listOf(TopRecipientTotal(name = "Bob Sterling", totalOutflow = 400, count = 1)),
                        hasNotices = true,
                        compactCardPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        onOpenGuardrails = {},
                        onRequestClearHistory = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("transactions_insights_card").assertIsDisplayed()
        val toggleBounds = composeRule.onNodeWithTag("transactions_insights_toggle")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val badgeBounds = composeRule.onNodeWithTag("transactions_budget_alert_pill", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected over-budget status badge to measure positive width (highContrast=$highContrast, bounds=$badgeBounds)",
            badgeBounds.right - badgeBounds.left > 0.dp,
        )
        assertTrue(
            "Expected over-budget status badge to leave room for the 20dp expand icon on 360dp viewport " +
                "(highContrast=$highContrast, badgeRight=${badgeBounds.right}, toggleRight=${toggleBounds.right})",
            toggleBounds.right - badgeBounds.right >= 20.dp,
        )
        composeRule.onNodeWithTag("transactions_daily_budget_card").assertDoesNotExist()
        composeRule.onNodeWithTag("transactions_top_payers_card").assertDoesNotExist()
        composeRule.onNodeWithTag("transactions_top_recipients_card").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("transactions_insights_toggle").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("transactions_budget_alert_pill", useUnmergedTree = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("transactions_today_net_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_7d_net_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_30d_net_card").assertIsDisplayed()

        val budgetBounds = composeRule.onNodeWithTag("transactions_daily_budget_card")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val payersBounds = composeRule.onNodeWithTag("transactions_top_payers_card")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val recipientsBounds = composeRule.onNodeWithTag("transactions_top_recipients_card")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected subtle Terminal divider and spacing between daily budget and top payers " +
                "(highContrast=$highContrast, gap=${payersBounds.top - budgetBounds.bottom})",
            payersBounds.top - budgetBounds.bottom > 0.dp,
        )
        assertTrue(
            "Expected subtle Terminal divider and spacing between top payers and top recipients " +
                "(highContrast=$highContrast, gap=${recipientsBounds.top - payersBounds.bottom})",
            recipientsBounds.top - payersBounds.bottom > 0.dp,
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun transactionsInsightsSectionReflowsToSingleColumnWithoutEllipsisAt320dpAnd200PercentFontScale() {
        val todayInflow = 1_200
        val sevenDayInflow = 4_500
        val thirtyDayInflow = 9_800
        val todayOutflow = 1_250_500
        val sevenDayOutflow = 2_450_750
        val thirtyDayOutflow = 9_876_543

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(320.dp)) {
                        TransactionsInsightsSection(
                            expanded = true,
                            onToggleExpanded = {},
                            todayInflow = todayInflow,
                            sevenDayInflow = sevenDayInflow,
                            thirtyDayInflow = thirtyDayInflow,
                            todayOutflow = todayOutflow,
                            sevenDayOutflow = sevenDayOutflow,
                            thirtyDayOutflow = thirtyDayOutflow,
                            dailyCapLinden = 500,
                            topPayers = listOf(TopPayerTotal(name = "Alice Vance", totalInflow = 1200, count = 2)),
                            topRecipients = listOf(TopRecipientTotal(name = "Bob Sterling", totalOutflow = 400, count = 1)),
                            hasNotices = true,
                            compactCardPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            onOpenGuardrails = {},
                            onRequestClearHistory = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val todayBounds = composeRule.onNodeWithTag("transactions_today_net_card")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val sevenDayBounds = composeRule.onNodeWithTag("transactions_7d_net_card")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val thirtyDayBounds = composeRule.onNodeWithTag("transactions_30d_net_card")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected 7d metric card to stack below Today card at 320dp and 2.0f font scale " +
                "(todayBottom=${todayBounds.bottom}, sevenDayTop=${sevenDayBounds.top})",
            sevenDayBounds.top >= todayBounds.bottom,
        )
        assertTrue(
            "Expected 30d metric card to stack below 7d card at 320dp and 2.0f font scale " +
                "(sevenDayBottom=${sevenDayBounds.bottom}, thirtyDayTop=${thirtyDayBounds.top})",
            thirtyDayBounds.top >= sevenDayBounds.bottom,
        )
        assertEquals(
            "Expected single-column metric cards to share full-width left bound",
            todayBounds.left.value,
            sevenDayBounds.left.value,
            1f,
        )
        assertEquals(
            "Expected single-column metric cards to share full-width right bound",
            todayBounds.right.value,
            thirtyDayBounds.right.value,
            1f,
        )

        val expectedAmounts = listOf(
            "transactions_today_net_card" to LocaleFormatters.formatSignedLinden(todayInflow - todayOutflow),
            "transactions_7d_net_card" to LocaleFormatters.formatSignedLinden(sevenDayInflow - sevenDayOutflow),
            "transactions_30d_net_card" to LocaleFormatters.formatSignedLinden(thirtyDayInflow - thirtyDayOutflow),
        )
        expectedAmounts.forEach { (cardTag, formattedAmount) ->
            val amountNode = composeRule.onNode(
                hasText(formattedAmount) and hasAnyAncestor(hasTestTag(cardTag)),
                useUnmergedTree = true,
            )
            val _ = amountNode.assertIsDisplayed()
            assertUntruncatedText("$cardTag ($formattedAmount)", amountNode)
        }
    }

    @Test
    fun transactionsInsightsSectionExposesHeadingSelectableGroupAndAssertiveOverBudgetSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.width(420.dp)) {
                    TransactionsInsightsSection(
                        expanded = true,
                        onToggleExpanded = {},
                        todayInflow = 1200,
                        sevenDayInflow = 4500,
                        thirtyDayInflow = 9800,
                        todayOutflow = 900,
                        sevenDayOutflow = 1500,
                        thirtyDayOutflow = 3200,
                        dailyCapLinden = 500,
                        topPayers = listOf(TopPayerTotal(name = "Alice Vance", totalInflow = 1200, count = 2)),
                        topRecipients = listOf(TopRecipientTotal(name = "Bob Sterling", totalOutflow = 400, count = 1)),
                        hasNotices = true,
                        compactCardPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        onOpenGuardrails = {},
                        onRequestClearHistory = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 420dp viewport at 1.0f font scale keeps all 3 metric cards in a horizontal row.
        val todayBounds = composeRule.onNodeWithTag("transactions_today_net_card")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val sevenDayBounds = composeRule.onNodeWithTag("transactions_7d_net_card")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val thirtyDayBounds = composeRule.onNodeWithTag("transactions_30d_net_card")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 3-column horizontal metric row on 420dp viewport",
            todayBounds.right <= sevenDayBounds.left && sevenDayBounds.right <= thirtyDayBounds.left,
        )

        val headingMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        val _ = composeRule.onNodeWithText(
            app.getString(R.string.transactions_insights_title),
            useUnmergedTree = true,
        ).assert(headingMatcher)
        val _ = composeRule.onNodeWithText(
            app.getString(R.string.transactions_top_payers_title),
            useUnmergedTree = true,
        ).assert(headingMatcher)
        val _ = composeRule.onNodeWithText(
            app.getString(R.string.transactions_top_recipients_title),
            useUnmergedTree = true,
        ).assert(headingMatcher)

        val _ = composeRule.onNodeWithTag("transactions_insights_mode_toggle")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))
        val radioRoleMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
        val _ = composeRule.onNodeWithTag("transactions_insights_mode_inflow").assert(radioRoleMatcher)
        val _ = composeRule.onNodeWithTag("transactions_insights_mode_outflow").assert(radioRoleMatcher)
        val _ = composeRule.onNodeWithTag("transactions_insights_mode_net").assert(radioRoleMatcher)

        val overBanner = composeRule.onNodeWithTag("transactions_daily_budget_over_banner")
        val _ = overBanner
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        val _ = composeRule.onNodeWithText(
            app.getString(R.string.transactions_daily_budget_over, 400),
            useUnmergedTree = true,
        ).assertIsDisplayed()
    }

    @Test
    fun spendGuardrailsConfigDialogExposesSelectableGroupAndRadioRoleOnModeChips() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SpendGuardrailsConfigDialog(
                    host = app.host,
                    initialConfig = LindenSpendGuardrailConfig(
                        dailyCapLinden = 1000,
                        singlePaymentThresholdLinden = 500,
                        mode = SpendGuardrailMode.SOFT_WARNING,
                        duplicateWindowSeconds = 60,
                    ),
                    onDismiss = {},
                    onSave = {},
                )
            }
        }
        composeRule.waitForIdle()

        val radioRoleMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
        val selectableGroupAncestor = hasAnyAncestor(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup),
        )
        val _ = composeRule.onNodeWithTag("guardrails_mode_soft")
            .assert(radioRoleMatcher)
            .assert(selectableGroupAncestor)
        val _ = composeRule.onNodeWithTag("guardrails_mode_hard")
            .assert(radioRoleMatcher)
            .assert(selectableGroupAncestor)
    }

    private fun assertUntruncatedText(
        label: String,
        node: SemanticsNodeInteraction,
    ) {
        val results = mutableListOf<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
        val invoked = action?.invoke(results) == true
        assertTrue("Expected GetTextLayoutResult action on $label", invoked)
        assertTrue("Expected TextLayoutResult on $label", results.isNotEmpty())
        val layout = results.first()
        assertTrue("Expected $label to render at least one line", layout.lineCount >= 1)
        assertFalse(
            "Expected $label not to overflow height (didOverflowHeight=${layout.didOverflowHeight}, size=${layout.size})",
            layout.didOverflowHeight,
        )
        for (lineIndex in 0 until layout.lineCount) {
            val renderedLineWidth = layout.getLineRight(lineIndex) - layout.getLineLeft(lineIndex)
            assertTrue(
                "Expected $label line $lineIndex to measure positive width (was $renderedLineWidth)",
                renderedLineWidth > 0f,
            )
            assertTrue(
                "Expected $label line $lineIndex rendered width ($renderedLineWidth) to fit within layout width " +
                    "(${layout.size.width}) for '${layout.layoutInput.text}'",
                renderedLineWidth <= layout.size.width.toFloat() + 0.5f,
            )
            assertFalse(
                "Expected $label line $lineIndex not to be ellipsized",
                layout.isLineEllipsized(lineIndex),
            )
        }
    }

    @Test
    fun transactionsInsightsSectionRendersRunwayMonthlyWeeklyBudgetsAndCategoryFilter() {
        var selectedCategory by mutableStateOf<SpendCategory?>(null)
        val runway = BalanceRunwayForecast(
            currentBalanceLinden = 18_450,
            status = BalanceRunwayStatus.BURNING,
            daysRemaining = 24,
            avgDailyNetBurnLinden = 768.0,
            rolling30DayNetLinden = -23_040,
            estimatedZeroDate = java.time.LocalDate.of(2026, 1, 24),
            wishlistBuyLinden = 1_800,
            wishlistRunwayDeltaDays = 2,
        )
        val breakdown = listOf(
            CategorySpendTotal(
                category = SpendCategory.RENT_AND_LAND,
                totalOutflowLinden = 12_000,
                transactionCount = 2,
                shareFraction = 0.56f,
                sharePercent = 56,
            ),
            CategorySpendTotal(
                category = SpendCategory.SHOPPING_AND_FASHION,
                totalOutflowLinden = 6_450,
                transactionCount = 5,
                shareFraction = 0.30f,
                sharePercent = 30,
            ),
        )
        val cycle = MonthlyBudgetCycle(
            startDateInclusive = java.time.LocalDate.of(2026, 1, 1),
            nextResetDateExclusive = java.time.LocalDate.of(2026, 2, 1),
            resetDayOfMonth = 1,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                ) {
                    TransactionsInsightsSection(
                        expanded = true,
                        onToggleExpanded = {},
                        todayOutflow = 800,
                        sevenDayOutflow = 4_200,
                        thirtyDayOutflow = 18_450,
                        dailyCapLinden = 2_000,
                        weeklyOutflow = 4_200,
                        weeklyCapLinden = 6_000,
                        monthlyOutflow = 18_450,
                        monthlyCapLinden = 25_000,
                        monthlyCycle = cycle,
                        balanceRunway = runway,
                        categoryBreakdown = breakdown,
                        selectedCategoryFilter = selectedCategory,
                        onToggleCategoryFilter = { category ->
                            selectedCategory = if (selectedCategory == category) null else category
                        },
                        topRecipients = emptyList(),
                        hasNotices = true,
                        compactCardPadding = PaddingValues(12.dp),
                        onOpenGuardrails = {},
                        onRequestClearHistory = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("transactions_balance_runway_card").assertExists()
        val _ = composeRule.onNodeWithTag("transactions_balance_runway_headline").assertExists()
        val _ = composeRule.onNodeWithTag("transactions_balance_runway_wishlist_delta").assertExists()
        val _ = composeRule.onNodeWithTag("transactions_monthly_budget_card").assertExists()
        val _ = composeRule.onNodeWithTag("transactions_weekly_budget_card").assertExists()
        val _ = composeRule.onNodeWithTag("transactions_daily_budget_card").assertExists()
        val _ = composeRule.onNodeWithTag("transactions_spend_by_category_card").assertExists()

        // Tap Rent & Land row to filter, tap again to clear
        val rentRow = composeRule.onNodeWithTag("transactions_category_row_${SpendCategory.RENT_AND_LAND.name}")
        val _ = rentRow.performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(SpendCategory.RENT_AND_LAND, selectedCategory)
        val _ = composeRule.onNodeWithText("Filtered by: Rent & Land (tap again to clear)", substring = true).assertExists()

        val _ = rentRow.performClick()
        composeRule.waitForIdle()
        assertNull(selectedCategory)
    }

    @Test
    fun spendGuardrailBannerDisplaysWeeklyMonthlyAndCategoryCapAlerts() {
        val nowMs = System.currentTimeMillis()
        val ledger = listOf(
            PaymentNotice(
                id = 1L,
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.CONFIRMED,
                targetId = null,
                targetName = "CasperVend Boutique",
                isResident = false,
                amount = 1_900,
                timestampMs = nowMs - 60_000L,
            ),
        )
        val evaluation = LindenSpendGuardrailEvaluator.evaluate(
            amount = 300,
            targetId = UUID.randomUUID(),
            targetName = "CasperVend Dress",
            ledger = ledger,
            config = LindenSpendGuardrailConfig(
                weeklyCapLinden = 2_000,
                monthlyCapLinden = 2_100,
                categoryMonthlyCaps = mapOf(SpendCategory.SHOPPING_AND_FASHION to 2_000),
                mode = SpendGuardrailMode.SOFT_WARNING,
            ),
            nowMs = nowMs,
            category = SpendCategory.SHOPPING_AND_FASHION,
        )
        assertTrue(evaluation.exceedsWeeklyCap)
        assertTrue(evaluation.exceedsMonthlyCap)
        assertTrue(evaluation.exceedsCategoryMonthlyCap)
        assertTrue(evaluation.requiresExplicitConfirmation)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SpendGuardrailBanner(
                    evaluation = evaluation,
                    paymentAmount = 300,
                    acknowledged = false,
                    onAcknowledgedChange = {},
                    bannerTestTag = "test_monthly_guardrail_banner",
                    ackToggleTestTag = "test_monthly_guardrail_ack",
                )
            }
        }

        val _ = composeRule.onNodeWithTag("test_monthly_guardrail_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("weekly limit", substring = true).assertExists()
        val _ = composeRule.onNodeWithText("monthly limit", substring = true).assertExists()
        val _ = composeRule.onNodeWithText("monthly category limit", substring = true).assertExists()
        val _ = composeRule.onNodeWithTag("test_monthly_guardrail_ack").assertIsDisplayed()
    }

    @Test
    fun spendGuardrailBannerHardBlocksWeeklyAndMonthlyCaps() {
        val nowMs = System.currentTimeMillis()
        val ledger = listOf(
            PaymentNotice(
                id = 2L,
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.CONFIRMED,
                targetId = null,
                targetName = "Mainland Tier Box",
                isResident = false,
                amount = 4_800,
                timestampMs = nowMs - 60_000L,
            ),
        )
        val evaluation = LindenSpendGuardrailEvaluator.evaluate(
            amount = 500,
            targetId = UUID.randomUUID(),
            targetName = "Mainland Tier Box",
            ledger = ledger,
            config = LindenSpendGuardrailConfig(
                weeklyCapLinden = 5_000,
                monthlyCapLinden = 5_000,
                mode = SpendGuardrailMode.HARD_BLOCK,
            ),
            nowMs = nowMs,
            category = SpendCategory.RENT_AND_LAND,
        )
        assertTrue(evaluation.exceedsWeeklyCap)
        assertTrue(evaluation.exceedsMonthlyCap)
        assertTrue(evaluation.isHardBlocked)
        assertFalse(evaluation.requiresExplicitConfirmation)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SpendGuardrailBanner(
                    evaluation = evaluation,
                    paymentAmount = 500,
                    acknowledged = false,
                    onAcknowledgedChange = {},
                    bannerTestTag = "test_hard_block_guardrail_banner",
                    ackToggleTestTag = "test_hard_block_guardrail_ack",
                )
            }
        }

        val _ = composeRule.onNodeWithTag("test_hard_block_guardrail_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Blocked by Spend Guardrail", substring = true).assertExists()
        val _ = composeRule.onNodeWithText("weekly limit", substring = true).assertExists()
        val _ = composeRule.onNodeWithText("monthly limit", substring = true).assertExists()
        composeRule.onNodeWithTag("test_hard_block_guardrail_ack").assertDoesNotExist()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun transactionsScreenCategoryRowTapFiltersLedgerRows() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val accountKey = app.host.activeAccountKey()
        val now = System.currentTimeMillis()
        app.host.lindenLedger.onSessionNoticesChanged(
            accountKey,
            listOf(
                PaymentNotice(
                    id = 801L,
                    targetId = UUID.randomUUID(),
                    targetName = "Bellisseria Tier Box",
                    amount = 2_500,
                    direction = PaymentDirection.OUTGOING,
                    isResident = false,
                    status = PaymentStatus.CONFIRMED,
                    description = "Monthly land tier",
                    timestampMs = now - 60_000L,
                ),
                PaymentNotice(
                    id = 802L,
                    targetId = UUID.randomUUID(),
                    targetName = "CasperVend Couture",
                    amount = 900,
                    direction = PaymentDirection.OUTGOING,
                    isResident = false,
                    status = PaymentStatus.CONFIRMED,
                    description = "Mesh outfit purchase",
                    timestampMs = now - 120_000L,
                ),
            ),
        )
        app.host.lindenLedger.updateSpendGuardrails(
            accountKey,
            LindenSpendGuardrailConfig(
                dailyCapLinden = 5_000,
                monthlyCapLinden = 15_000,
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_TRANSACTIONS, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 411.dp, height = 891.dp)) {
                    TransactionsScreen(host = app.host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("transactions_insights_toggle").performClick()
        composeRule.waitForIdle()

        val rentCategoryTag = "transactions_category_row_${SpendCategory.RENT_AND_LAND.name}"
        val _ = composeRule.onNodeWithTag("transactions_notices_list")
            .performScrollToNode(hasTestTag(rentCategoryTag))
        val _ = composeRule.onNodeWithTag(rentCategoryTag).performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("transactions_notices_list")
            .performScrollToNode(hasTestTag("transactions_notice_row_801"))
        val _ = composeRule.onNodeWithTag("transactions_notice_row_801").assertExists()
        composeRule.onNodeWithTag("transactions_notice_row_802").assertDoesNotExist()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun brutalistAndTerminalSpendAnalyticsCardsOmitRedundantLeadingDividersAndKeepSingleBoxBorder() {
        val activePack = mutableStateOf(LayoutPacks.BRUTALIST)
        val compactPadding = PaddingValues(12.dp)
        val breakdown = listOf(
            CategorySpendTotal(
                category = SpendCategory.RENT_AND_LAND,
                totalOutflowLinden = 2_500,
                transactionCount = 2,
                shareFraction = 0.7f,
                sharePercent = 70,
            ),
            CategorySpendTotal(
                category = SpendCategory.SHOPPING_AND_FASHION,
                totalOutflowLinden = 1_000,
                transactionCount = 1,
                shareFraction = 0.3f,
                sharePercent = 30,
            ),
        )
        val topPayers = listOf(
            TopPayerTotal(
                name = "Atelier Patron",
                totalInflow = 1_800,
                count = 2,
            ),
        )
        val topRecipients = listOf(
            TopRecipientTotal(
                name = "Bellisseria Tier Box",
                totalOutflow = 2_500,
                count = 1,
            ),
        )

        composeRule.setContent {
            val pack = activePack.value
            key(pack.key) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = pack,
                ) {
                    Column(
                        modifier = Modifier
                            .width(360.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Column(modifier = Modifier.testTag("budget_envelope_host")) {
                            BudgetEnvelopeTile(
                                title = "Daily Budget",
                                progressText = "L$ 300 / L$ 500",
                                spentLinden = 300,
                                capLinden = 500,
                                overMessage = "Over daily budget",
                                compactCardPadding = compactPadding,
                                cardTestTag = "transactions_daily_budget_card",
                                overBannerTestTag = "transactions_daily_budget_over_banner",
                            )
                        }
                        Column(modifier = Modifier.testTag("spend_by_category_host")) {
                            SpendByCategoryCard(
                                breakdown = breakdown,
                                selectedCategory = null,
                                onSelectCategory = {},
                                compactCardPadding = compactPadding,
                            )
                        }
                        Column(modifier = Modifier.testTag("top_counterparties_host")) {
                            TransactionsTopCounterpartiesSection(
                                activeMode = TransactionsInsightsMode.NET,
                                topPayers = topPayers,
                                topRecipients = topRecipients,
                                compactCardPadding = compactPadding,
                            )
                        }
                    }
                }
            }
        }

        fun directLayoutChildren(hostTag: String): List<LayoutInfo> {
            val layoutInfo = composeRule.onNodeWithTag(hostTag).fetchSemanticsNode().layoutInfo
            val childrenMethod = runCatching { layoutInfo.javaClass.getMethod("getChildren\$ui_release") }.getOrNull()
                ?: layoutInfo.javaClass.getMethod("getChildren")
            childrenMethod.isAccessible = true
            return (childrenMethod.invoke(layoutInfo) as List<*>).filterIsInstance<LayoutInfo>()
        }

        listOf(LayoutPacks.BRUTALIST, LayoutPacks.TERMINAL).forEach { pack ->
            composeRule.runOnIdle { activePack.value = pack }
            composeRule.waitForIdle()

            assertEquals(
                "${pack.key}: BudgetEnvelopeTile must not emit a leading divider above its ThemedSurface",
                1,
                directLayoutChildren("budget_envelope_host").size,
            )
            assertEquals(
                "${pack.key}: SpendByCategoryCard must not emit a leading divider above its ThemedSurface",
                1,
                directLayoutChildren("spend_by_category_host").size,
            )
            assertEquals(
                "${pack.key}: TransactionsTopCounterpartiesSection must not emit leading dividers above Top Payers or Top Recipients",
                2,
                directLayoutChildren("top_counterparties_host").size,
            )

            listOf(
                "transactions_daily_budget_card",
                "transactions_spend_by_category_card",
                "transactions_top_payers_card",
                "transactions_top_recipients_card",
            ).forEach { cardTag ->
                val borders = composeRule.onNodeWithTag(cardTag)
                    .assertExists()
                    .fetchSemanticsNode()
                    .observedBorders()
                assertEquals(
                    "${pack.key}: $cardTag must render a single 1.dp box border, got $borders",
                    1,
                    borders.size,
                )
                assertEquals(
                    "${pack.key}: $cardTag border width must be 1.dp",
                    1.dp,
                    borders.single().width,
                )
            }
        }

        listOf(LayoutPacks.COMPACT, LayoutPacks.DEFAULT).forEach { pack ->
            composeRule.runOnIdle { activePack.value = pack }
            composeRule.waitForIdle()

            assertEquals(
                "${pack.key}: BudgetEnvelopeTile should emit one surface child",
                1,
                directLayoutChildren("budget_envelope_host").size,
            )
            assertEquals(
                "${pack.key}: SpendByCategoryCard should emit one surface child",
                1,
                directLayoutChildren("spend_by_category_host").size,
            )
            assertEquals(
                "${pack.key}: TransactionsTopCounterpartiesSection should emit two surface children",
                2,
                directLayoutChildren("top_counterparties_host").size,
            )
            val _ = composeRule.onNodeWithTag("transactions_daily_budget_card").assertExists()
            val _ = composeRule.onNodeWithTag("transactions_spend_by_category_card").assertExists()
            val _ = composeRule.onNodeWithTag("transactions_top_payers_card").assertExists()
            val _ = composeRule.onNodeWithTag("transactions_top_recipients_card").assertExists()
        }
    }
}
