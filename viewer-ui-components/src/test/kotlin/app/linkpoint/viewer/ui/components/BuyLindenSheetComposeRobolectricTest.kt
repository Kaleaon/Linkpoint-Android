package app.linkpoint.viewer.ui.components

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.commerce.CurrencyFailureReason
import app.linkpoint.core.commerce.CurrencyPurchaseResult
import app.linkpoint.core.commerce.CurrencyQuote
import app.linkpoint.core.commerce.CurrencyQuoteResult
import app.linkpoint.core.login.Grid
import app.linkpoint.core.net.EndpointBlockedException
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class BuyLindenSheetComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun pureLogicHelpersComputeShortfallFormatCentsAndGateConfirmation() {
        assertEquals(1250, BuyLindenSheetLogic.computeShortfall(requiredAmount = 2500, currentBalance = 1250))
        assertNull(BuyLindenSheetLogic.computeShortfall(requiredAmount = 1000, currentBalance = 1250))
        assertNull(BuyLindenSheetLogic.computeShortfall(requiredAmount = 0, currentBalance = 0))
        assertEquals(500, BuyLindenSheetLogic.computeShortfall(requiredAmount = 500, currentBalance = null))

        assertEquals("5.32", BuyLindenSheetLogic.formatCentsToDollars(532, Locale.US))
        assertEquals("0.00", BuyLindenSheetLogic.formatCentsToDollars(0, Locale.US))
        assertEquals("10.05", BuyLindenSheetLogic.formatCentsToDollars(1005, Locale.US))

        assertEquals("1250", BuyLindenSheetLogic.sanitizeLindenDigits("L$ 1,250abc"))
        assertEquals(1250, BuyLindenSheetLogic.parseLindenInput("1250"))
        assertNull(BuyLindenSheetLogic.parseLindenInput("0"))
        assertNull(BuyLindenSheetLogic.parseLindenInput(""))

        val quote = CurrencyQuote(estimatedCostCents = 532, currencyBuy = 1250)
        assertTrue(
            BuyLindenSheetLogic.canConfirmPurchase(
                helperUri = Grid.AGNI.helperUri,
                requestedAmount = 1250,
                quote = quote,
                quoting = false,
                purchasing = false,
            ),
        )
        // Amount mismatch invalidates confirmation until a fresh quote matches
        assertFalse(
            BuyLindenSheetLogic.canConfirmPurchase(
                helperUri = Grid.AGNI.helperUri,
                requestedAmount = 1500,
                quote = quote,
                quoting = false,
                purchasing = false,
            ),
        )
        // Quoting or purchasing disables confirmation
        assertFalse(
            BuyLindenSheetLogic.canConfirmPurchase(
                helperUri = Grid.AGNI.helperUri,
                requestedAmount = 1250,
                quote = quote,
                quoting = true,
                purchasing = false,
            ),
        )
        assertFalse(
            BuyLindenSheetLogic.canConfirmPurchase(
                helperUri = Grid.AGNI.helperUri,
                requestedAmount = 1250,
                quote = quote,
                quoting = false,
                purchasing = true,
            ),
        )
    }

    @Test
    fun shortfallPrefillLoadsLiveQuoteInvalidatesOnEditAndConfirmsPurchase() {
        val secondQuoteGate = CompletableDeferred<CurrencyQuoteResult>()
        val quotedAmounts = mutableListOf<Int>()
        var submittedAmount: Int? = null
        var submittedCostCents: Int? = null
        var purchasedCallbackAmount: Int? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuyLindenSheet(
                    activeGrid = Grid.AGNI,
                    currentBalance = 1250,
                    shortfallAmountLinden = 1250,
                    purchaseContextLabel = "Sky Penthouse Parcel",
                    quoteDebounceMs = 0L,
                    quoteFetcher = { _, amount, _ ->
                        quotedAmounts += amount
                        if (amount == 1250) {
                            CurrencyQuoteResult.Success(
                                CurrencyQuote(
                                    estimatedCostCents = 532,
                                    currencyBuy = 1250,
                                ),
                            )
                        } else {
                            secondQuoteGate.await()
                        }
                    },
                    purchaseExecutor = { _, amount, costCents, _ ->
                        submittedAmount = amount
                        submittedCostCents = costCents
                        CurrencyPurchaseResult.Success(
                            currencyBought = amount,
                            estimatedCostCents = costCents,
                        )
                    },
                    onDismiss = {},
                    onPurchaseSuccess = { purchasedCallbackAmount = it },
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            quotedAmounts.contains(1250)
        }
        composeRule.waitForIdle()

        // Shortfall strip, prefilled input, Exact chip, and live quote card are shown
        val _ = composeRule.onNodeWithTag("buy_linden_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("buy_linden_shortfall_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("buy_linden_preset_exact").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("buy_linden_estimated_cost").assertTextContains("5.32", substring = true)
        val _ = composeRule.onNodeWithTag("buy_linden_current_balance").assertTextContains("1,250", substring = true)
        val _ = composeRule.onNodeWithTag("buy_linden_projected_balance").assertTextContains("2,500", substring = true)
        val _ = composeRule.onNodeWithTag("buy_linden_confirm_button").assertIsEnabled()

        // Editing amount immediately invalidates/disables confirmation until fresh quote returns
        composeRule.onNodeWithTag("buy_linden_amount_input").performTextClearance()
        composeRule.onNodeWithTag("buy_linden_amount_input").performTextInput("1750")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("buy_linden_confirm_button").assertIsNotEnabled()

        // Completing the fresh quote re-enables confirmation with updated estimated cost and projected balance
        val _ = secondQuoteGate.complete(
            CurrencyQuoteResult.Success(
                CurrencyQuote(
                    estimatedCostCents = 745,
                    currencyBuy = 1750,
                ),
            ),
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("buy_linden_estimated_cost").assertTextContains("7.45", substring = true)
        val _ = composeRule.onNodeWithTag("buy_linden_projected_balance").assertTextContains("3,000", substring = true)
        val _ = composeRule.onNodeWithTag("buy_linden_confirm_button").assertIsEnabled()

        // Tapping confirm invokes buyCurrency with exact quoted cents and notifies parent callback
        composeRule.onNodeWithTag("buy_linden_confirm_button").performClick()
        composeRule.waitForIdle()

        assertEquals(1750, submittedAmount)
        assertEquals(745, submittedCostCents)
        assertEquals(1750, purchasedCallbackAmount)
    }

    @Test
    fun billingErrorDisplaysMessageAndOpensValidatedHttpsErrorUri() {
        var openedUrl: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuyLindenSheet(
                    activeGrid = Grid.AGNI,
                    currentBalance = 100,
                    shortfallAmountLinden = 500,
                    quoteDebounceMs = 0L,
                    quoteFetcher = { _, _, _ ->
                        CurrencyQuoteResult.BillingError(
                            message = "Please add a payment method on file.",
                            errorUri = "https://accounts.secondlife.com/billing_information/",
                        )
                    },
                    onOpenExternalUrl = { url ->
                        openedUrl = url
                        true
                    },
                    onDismiss = {},
                    onPurchaseSuccess = {},
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("buy_linden_error_banner").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("buy_linden_confirm_button").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("buy_linden_billing_url_button").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("buy_linden_billing_url_button").performClick()
        composeRule.waitForIdle()
        assertEquals("https://accounts.secondlife.com/billing_information/", openedUrl)
    }

    @Test
    fun missingHelperUriFallsBackToValidatedBuyCurrencyUrl() {
        val gridWithoutHelper = Grid(
            key = "custom-grid",
            label = "Custom Grid",
            loginUrl = "https://custom.example/login",
            buyCurrencyUrl = "https://custom.example/buy",
            helperUri = "",
        )
        var openedUrl: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuyLindenSheet(
                    activeGrid = gridWithoutHelper,
                    currentBalance = 200,
                    quoteDebounceMs = 0L,
                    onOpenExternalUrl = { url ->
                        openedUrl = url
                        true
                    },
                    onDismiss = {},
                    onPurchaseSuccess = {},
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("buy_linden_helper_unavailable_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("buy_linden_fallback_web_button").assertIsDisplayed()
        composeRule.onNodeWithTag("buy_linden_fallback_web_button").performClick()
        composeRule.waitForIdle()
        assertEquals("https://custom.example/buy", openedUrl)
    }

    private fun readBannerText(): String {
        val node = composeRule.onNodeWithTag("buy_linden_error_banner").performScrollTo().fetchSemanticsNode()
        return node.config.getOrElseNullable(SemanticsProperties.Text) { emptyList() }
            .orEmpty()
            .joinToString(" ") { it.text }
    }

    @Test
    fun quoteNetworkErrorsSanitizeRawMessagesAndKeepRetryAction() {
        val cases = listOf(
            CurrencyQuoteResult.NetworkError(
                message = "RAW_TIMEOUT_SECRET_123",
                reason = CurrencyFailureReason.TIMEOUT,
                cause = SocketTimeoutException("RAW_TIMEOUT_SECRET_123"),
            ) to "timed out",
            CurrencyQuoteResult.NetworkError(
                message = "RAW_DNS_SECRET_456",
                reason = CurrencyFailureReason.NETWORK,
                cause = UnknownHostException("RAW_DNS_SECRET_456"),
            ) to "Unable to reach the server",
            CurrencyQuoteResult.NetworkError(
                message = "RAW_POLICY_SECRET_789",
                reason = CurrencyFailureReason.ENDPOINT_BLOCKED,
                cause = EndpointBlockedException("RAW_POLICY_SECRET_789"),
            ) to "Could not fetch a live quote.",
            CurrencyQuoteResult.NetworkError(
                message = "RAW_DISCONNECTED_SECRET",
                reason = CurrencyFailureReason.DISCONNECTED,
            ) to "Not connected",
            CurrencyQuoteResult.NetworkError(
                message = "RAW_CUSTOM_TEST_DOUBLE_SECRET",
            ) to "Could not fetch a live quote.",
        )
        var attempt = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuyLindenSheet(
                    activeGrid = Grid.AGNI,
                    currentBalance = 100,
                    shortfallAmountLinden = 500,
                    quoteDebounceMs = 0L,
                    quoteFetcher = { _, _, _ ->
                        val current = cases[attempt.coerceAtMost(cases.lastIndex)].first
                        attempt++
                        current
                    },
                    onDismiss = {},
                    onPurchaseSuccess = {},
                )
            }
        }

        for ((networkError, expectedSubstring) in cases) {
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("buy_linden_error_banner").performScrollTo().assertIsDisplayed()
            val bannerText = readBannerText()
            assertFalse("Raw error leaked into banner: $bannerText", bannerText.contains("RAW_"))
            assertTrue(
                "Expected banner '$bannerText' to contain '$expectedSubstring' for ${networkError.reason}",
                bannerText.contains(expectedSubstring, ignoreCase = true),
            )
            val _ = composeRule.onNodeWithTag("buy_linden_retry_quote_button").performScrollTo().assertIsDisplayed()
            if (attempt < cases.size) {
                composeRule.onNodeWithTag("buy_linden_retry_quote_button").performClick()
            }
        }
    }

    @Test
    fun purchaseNetworkErrorAndThrownExceptionSanitizeRawText() {
        var purchaseCall = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuyLindenSheet(
                    activeGrid = Grid.AGNI,
                    currentBalance = 100,
                    shortfallAmountLinden = 500,
                    quoteDebounceMs = 0L,
                    quoteFetcher = { _, amount, _ ->
                        CurrencyQuoteResult.Success(
                            CurrencyQuote(
                                estimatedCostCents = 210,
                                currencyBuy = amount,
                            ),
                        )
                    },
                    purchaseExecutor = { _, _, _, _ ->
                        purchaseCall++
                        if (purchaseCall == 1) {
                            CurrencyPurchaseResult.NetworkError(
                                message = "RAW_PURCHASE_POLICY_SECRET",
                                reason = CurrencyFailureReason.ENDPOINT_BLOCKED,
                                cause = EndpointBlockedException("RAW_PURCHASE_POLICY_SECRET"),
                            )
                        } else {
                            throw IllegalStateException("RAW_PURCHASE_EXCEPTION_SECRET")
                        }
                    },
                    onDismiss = {},
                    onPurchaseSuccess = {},
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("buy_linden_confirm_button").performClick()
        composeRule.waitForIdle()
        val firstBanner = readBannerText()
        assertFalse("Raw purchase NetworkError leaked: $firstBanner", firstBanner.contains("RAW_"))
        assertTrue(firstBanner.contains("Currency purchase failed.", ignoreCase = true))

        composeRule.onNodeWithTag("buy_linden_confirm_button").performClick()
        composeRule.waitForIdle()
        val secondBanner = readBannerText()
        assertFalse("Raw purchase exception leaked: $secondBanner", secondBanner.contains("RAW_"))
        assertTrue(secondBanner.contains("Currency purchase failed.", ignoreCase = true))
    }
}
