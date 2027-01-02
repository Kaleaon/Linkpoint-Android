package app.linkpoint.viewer.ui.components

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.commerce.CurrencyFailureReason
import app.linkpoint.core.commerce.CurrencyPurchaseResult
import app.linkpoint.core.commerce.CurrencyQuote
import app.linkpoint.core.commerce.CurrencyQuoteResult
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.toUserFacingError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Pure helper logic for [BuyLindenSheet] state, shortfall math, and confirmation gating. */
object BuyLindenSheetLogic {
    const val DEFAULT_STANDALONE_AMOUNT_LINDEN = 1_000
    const val MAX_BUY_AMOUNT_LINDEN = 1_000_000
    const val DEFAULT_QUOTE_DEBOUNCE_MS = 350L
    val SHORTFALL_ADD_PRESETS: List<Int> = listOf(500, 1_000, 2_500)
    val STANDALONE_PRESETS: List<Int> = listOf(500, 1_000, 2_500, 5_000)

    /** Computes the exact positive L$ shortfall required, or `null` when [currentBalance] covers [requiredAmount]. */
    fun computeShortfall(requiredAmount: Int, currentBalance: Int?): Int? {
        if (requiredAmount <= 0) return null
        val available = currentBalance ?: return requiredAmount
        val diff = requiredAmount - available
        return diff.takeIf { it > 0 }
    }

    /** Strips non-digit characters and parses a bounded positive L$ amount. */
    fun parseLindenInput(raw: String): Int? {
        val digits = raw.filter { it.isDigit() }
        if (digits.isEmpty()) return null
        val parsed = digits.toLongOrNull() ?: return null
        if (parsed <= 0L) return null
        return parsed.coerceAtMost(MAX_BUY_AMOUNT_LINDEN.toLong()).toInt()
    }

    /** Sanitizes user text input to digits only, capped at [MAX_BUY_AMOUNT_LINDEN]. */
    fun sanitizeLindenDigits(raw: String): String {
        val digits = raw.filter { it.isDigit() }.trimStart('0')
        if (digits.isEmpty()) return ""
        val parsed = digits.toLongOrNull() ?: return MAX_BUY_AMOUNT_LINDEN.toString()
        return parsed.coerceAtMost(MAX_BUY_AMOUNT_LINDEN.toLong()).toString()
    }

    /** Formats minor currency units (e.g., `503` cents) as a 2-decimal string (e.g., `"5.03"`). */
    fun formatCentsToDollars(cents: Int, locale: Locale = Locale.getDefault()): String = LocaleFormatters.formatDecimal(cents.toDouble() / 100.0, decimals = 2, locale = locale)

    /**
     * Returns true only when an explicit user tap on the Buy button is permitted:
     * a fresh [quote] exists for the exact [requestedAmount], no quote or purchase is in flight,
     * and the grid has a non-blank [helperUri].
     */
    fun canConfirmPurchase(
        helperUri: String,
        requestedAmount: Int?,
        quote: CurrencyQuote?,
        quoting: Boolean,
        purchasing: Boolean,
    ): Boolean = helperUri.isNotBlank() &&
        requestedAmount != null &&
        requestedAmount > 0 &&
        quote != null &&
        quote.currencyBuy == requestedAmount &&
        !quoting &&
        !purchasing
}

/** Validates [rawUrl] as a public `https://` URL and opens it in the external browser. */
fun launchValidatedCurrencyHttpsUrl(context: Context, rawUrl: String): Boolean {
    val safeUrl = LoginClient.sanitizeOptionalHttpsUrl(rawUrl).takeIf { it.isNotEmpty() } ?: return false
    return runCatching {
        val intent = Intent(Intent.ACTION_VIEW, safeUrl.toUri()).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}

private fun formatCurrencyNetworkError(
    context: Context,
    reason: CurrencyFailureReason,
    cause: Throwable?,
    @StringRes fallbackResId: Int,
    logTag: String,
): String = when (reason) {
    CurrencyFailureReason.DISCONNECTED ->
        context.getString(UiComponentsR.string.core_notice_not_connected)

    CurrencyFailureReason.SERVICE_UNAVAILABLE ->
        context.getString(UiComponentsR.string.buy_linden_error_service_unavailable)

    CurrencyFailureReason.RESPONSE_TOO_LARGE,
    CurrencyFailureReason.REDIRECT_BLOCKED,
    CurrencyFailureReason.HTTP_ERROR,
    CurrencyFailureReason.INVALID_RESPONSE,
    -> {
        if (cause != null) {
            try {
                val _ = Log.w(logTag, "Currency request failed ($reason): ${cause.message.orEmpty()}", cause)
            } catch (_: Throwable) {
                // Non-Android unit tests without android.util.Log stubbing.
            }
        }
        ViewerResourceBridge.resolveStringById(
            context,
            ViewerResourceBridge.stringResByName(
                "core_error_server_request_failed",
                "The server could not complete this request. Please try again.",
            ),
        )
    }

    else -> when {
        cause != null -> cause.toUserFacingError(
            context = context,
            fallbackResId = fallbackResId,
            logTag = logTag,
        )

        reason == CurrencyFailureReason.TIMEOUT -> ViewerResourceBridge.resolveStringById(
            context,
            ViewerResourceBridge.stringResByName(
                "core_error_timeout",
                "The request timed out. Please try again.",
            ),
        )

        reason == CurrencyFailureReason.NETWORK -> ViewerResourceBridge.resolveStringById(
            context,
            ViewerResourceBridge.stringResByName(
                "core_error_offline",
                "Unable to reach the server. Check your internet connection and try again.",
            ),
        )

        else -> context.getString(fallbackResId)
    }
}

/**
 * Shared in-viewer XML-RPC Buy Linden Dollars modal bottom sheet used across Transactions,
 * Balance & Pay modals, Object Buy, and Buy Land.
 *
 * Fetches a debounced live `getCurrencyQuote` estimate whenever the amount changes, invalidates
 * confirmation until a fresh quote for that exact amount loads, executes `buyCurrency` on explicit
 * confirmation, triggers `MoneyBalanceRequest` via [ViewerSession.buyCurrency], and notifies the
 * parent modal via [onPurchaseSuccess].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BuyLindenSheet(
    activeGrid: Grid,
    currentBalance: Int?,
    onDismiss: () -> Unit,
    onPurchaseSuccess: (purchasedLinden: Int) -> Unit,
    modifier: Modifier = Modifier,
    shortfallAmountLinden: Int? = null,
    purchaseContextLabel: String? = null,
    session: ViewerSession? = null,
    quoteFetcher: (suspend (helperUri: String, currencyBuy: Int, allowCleartext: Boolean) -> CurrencyQuoteResult)? = null,
    purchaseExecutor: (suspend (helperUri: String, currencyBuy: Int, estimatedCostCents: Int, allowCleartext: Boolean) -> CurrencyPurchaseResult)? = null,
    onOpenExternalUrl: ((String) -> Boolean)? = null,
    quoteDebounceMs: Long = BuyLindenSheetLogic.DEFAULT_QUOTE_DEBOUNCE_MS,
) {
    val context = LocalContext.current
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val monoFont = look.monoFontFamily
    val scope = rememberCoroutineScope()
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()

    val effectiveShortfall = shortfallAmountLinden?.takeIf { it > 0 }
    val initialAmount = effectiveShortfall ?: BuyLindenSheetLogic.DEFAULT_STANDALONE_AMOUNT_LINDEN
    val helperUri = activeGrid.helperUri.trim()
    val hasHelperUri = helperUri.isNotEmpty()
    val validatedFallbackUrl = remember(activeGrid.buyCurrencyUrl) {
        LoginClient.sanitizeOptionalHttpsUrl(activeGrid.buyCurrencyUrl).takeIf { it.isNotEmpty() }
    }
    val openUrl: (String) -> Boolean = onOpenExternalUrl ?: { url -> launchValidatedCurrencyHttpsUrl(context, url) }

    val serviceUnavailableMsg = stringResource(UiComponentsR.string.buy_linden_error_service_unavailable)
    val fetchQuote: suspend (String, Int, Boolean) -> CurrencyQuoteResult = quoteFetcher
        ?: { uri, amount, allowCleartext ->
            session?.getCurrencyQuote(uri, amount, allowCleartext)
                ?: CurrencyQuoteResult.NetworkError(
                    message = serviceUnavailableMsg,
                    reason = CurrencyFailureReason.SERVICE_UNAVAILABLE,
                )
        }
    val executeBuy: suspend (String, Int, Int, Boolean) -> CurrencyPurchaseResult = purchaseExecutor
        ?: { uri, amount, costCents, allowCleartext ->
            session?.buyCurrency(uri, amount, costCents, allowCleartext)
                ?: CurrencyPurchaseResult.NetworkError(
                    message = serviceUnavailableMsg,
                    reason = CurrencyFailureReason.SERVICE_UNAVAILABLE,
                )
        }

    var amountInput by rememberSaveable(effectiveShortfall) { mutableStateOf(initialAmount.toString()) }
    val parsedAmount = remember(amountInput) { BuyLindenSheetLogic.parseLindenInput(amountInput) }

    var activeQuote by remember { mutableStateOf<CurrencyQuote?>(null) }
    var quoting by remember { mutableStateOf(false) }
    var purchasing by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var billingErrorUri by remember { mutableStateOf<String?>(null) }
    var quoteRetryNonce by remember { mutableIntStateOf(0) }

    // Debounced live quote fetch: invalidates previous quote immediately on any amount edit.
    LaunchedEffect(helperUri, parsedAmount, quoteRetryNonce) {
        activeQuote = null
        errorMessage = null
        billingErrorUri = null
        if (!hasHelperUri || parsedAmount == null) {
            quoting = false
            return@LaunchedEffect
        }
        quoting = true
        if (quoteDebounceMs > 0L) {
            delay(quoteDebounceMs)
        }
        try {
            when (val result = fetchQuote(helperUri, parsedAmount, activeGrid.allowCleartextCaps)) {
                is CurrencyQuoteResult.Success -> {
                    activeQuote = result.quote
                    errorMessage = null
                    billingErrorUri = null
                }

                is CurrencyQuoteResult.BillingError -> {
                    activeQuote = null
                    errorMessage = result.message
                    billingErrorUri = result.errorUri
                }

                is CurrencyQuoteResult.NetworkError -> {
                    activeQuote = null
                    errorMessage = formatCurrencyNetworkError(
                        context = context,
                        reason = result.reason,
                        cause = result.cause,
                        fallbackResId = UiComponentsR.string.buy_linden_error_quote_failed,
                        logTag = "BuyLindenSheet",
                    )
                    billingErrorUri = null
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            activeQuote = null
            errorMessage = e.toUserFacingError(
                context = context,
                fallbackResId = UiComponentsR.string.buy_linden_error_quote_failed,
                logTag = "BuyLindenSheet",
            )
            billingErrorUri = null
        } finally {
            quoting = false
        }
    }

    val canConfirm = BuyLindenSheetLogic.canConfirmPurchase(
        helperUri = helperUri,
        requestedAmount = parsedAmount,
        quote = activeQuote,
        quoting = quoting,
        purchasing = purchasing,
    )

    val titleText = stringResource(UiComponentsR.string.buy_linden_title)
    val subtitleText = if (effectiveShortfall != null) {
        stringResource(UiComponentsR.string.buy_linden_subtitle)
    } else {
        stringResource(UiComponentsR.string.buy_linden_standalone_subtitle)
    }

    ThemedBottomSheet(
        onDismissRequest = { if (!purchasing) onDismiss() },
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        title = titleText,
        subtitle = subtitleText,
        canDismiss = !purchasing,
        modifier = modifier.testTag("buy_linden_sheet"),
        footer = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                if (hasHelperUri) {
                    val ctaLabel = when {
                        purchasing -> stringResource(UiComponentsR.string.buy_linden_purchasing)

                        quoting -> stringResource(UiComponentsR.string.buy_linden_fetching_quote)

                        parsedAmount != null -> stringResource(
                            UiComponentsR.string.buy_linden_confirm_cta,
                            LocaleFormatters.formatLinden(parsedAmount, locale = activeLocale),
                        )

                        else -> titleText
                    }
                    ThemedButton(
                        enabled = canConfirm,
                        onClick = {
                            val quote = activeQuote ?: return@ThemedButton
                            val amount = parsedAmount ?: return@ThemedButton
                            if (quote.currencyBuy != amount || purchasing) return@ThemedButton
                            scope.launch {
                                purchasing = true
                                errorMessage = null
                                billingErrorUri = null
                                try {
                                    when (
                                        val result = executeBuy(
                                            helperUri,
                                            amount,
                                            quote.estimatedCostCents,
                                            activeGrid.allowCleartextCaps,
                                        )
                                    ) {
                                        is CurrencyPurchaseResult.Success -> {
                                            onPurchaseSuccess(result.currencyBought)
                                        }

                                        is CurrencyPurchaseResult.BillingError -> {
                                            errorMessage = result.message
                                            billingErrorUri = result.errorUri
                                        }

                                        is CurrencyPurchaseResult.NetworkError -> {
                                            errorMessage = formatCurrencyNetworkError(
                                                context = context,
                                                reason = result.reason,
                                                cause = result.cause,
                                                fallbackResId = UiComponentsR.string.buy_linden_error_purchase_failed,
                                                logTag = "BuyLindenSheet",
                                            )
                                            billingErrorUri = null
                                        }
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    errorMessage = e.toUserFacingError(
                                        context = context,
                                        fallbackResId = UiComponentsR.string.buy_linden_error_purchase_failed,
                                        logTag = "BuyLindenSheet",
                                    )
                                } finally {
                                    purchasing = false
                                }
                            }
                        },
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("buy_linden_confirm_button"),
                    ) {
                        Text(
                            text = ctaLabel,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else if (validatedFallbackUrl != null) {
                    ThemedButton(
                        onClick = {
                            val _ = openUrl(validatedFallbackUrl)
                        },
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("buy_linden_fallback_web_button"),
                    ) {
                        Text(
                            text = stringResource(UiComponentsR.string.buy_linden_open_web_checkout),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.width(density.itemSpacing))
                        Icon(
                            imageVector = LinkpointIcons.Action.OpenExternal,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }

                ThemedButton(
                    enabled = !purchasing,
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("buy_linden_cancel_button"),
                ) {
                    Text(
                        text = viewerStringResource("action_cancel", "Cancel"),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        },
    ) {
        val cs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
        ) {
            // 1. Shortfall context strip (when opened from Object Buy, Pay, or Buy Land shortfall)
            if (effectiveShortfall != null) {
                val shortfallFormatted = LocaleFormatters.formatLinden(effectiveShortfall, locale = activeLocale)
                val contextName = purchaseContextLabel?.trim()?.takeIf { it.isNotEmpty() }
                val bannerText = if (contextName != null) {
                    stringResource(UiComponentsR.string.buy_linden_shortfall_banner, contextName, shortfallFormatted)
                } else {
                    stringResource(UiComponentsR.string.buy_linden_shortfall_banner_generic, shortfallFormatted)
                }
                ThemedInlineStatusBanner(
                    message = bannerText,
                    tone = StatusBadgeTone.WARNING,
                    icon = LinkpointIcons.Status.Warning,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("buy_linden_shortfall_banner"),
                )
            }

            if (!hasHelperUri) {
                ThemedInlineStatusBanner(
                    message = stringResource(UiComponentsR.string.buy_linden_helper_unavailable),
                    tone = StatusBadgeTone.NEUTRAL,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("buy_linden_helper_unavailable_banner"),
                )
            } else {
                // 2. Amount input + quick preset chips
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    Text(
                        text = stringResource(UiComponentsR.string.buy_linden_amount_label),
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.onSurfaceVariant,
                    )
                    ThemedTextField(
                        value = amountInput,
                        onValueChange = { raw ->
                            amountInput = BuyLindenSheetLogic.sanitizeLindenDigits(raw)
                        },
                        enabled = !purchasing,
                        singleLine = true,
                        leadingIcon = {
                            Text(
                                text = "L$",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontFamily = monoFont,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = cs.onSurfaceVariant,
                            )
                        },
                        textStyle = MaterialTheme.typography.titleLarge.copy(
                            fontFamily = monoFont,
                            fontWeight = FontWeight.Bold,
                        ),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("buy_linden_amount_input"),
                    )

                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("buy_linden_preset_chips"),
                        horizontalArrangement = Arrangement.spacedBy(density.itemSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (effectiveShortfall != null) {
                            item(key = "exact") {
                                ThemedChip(
                                    selected = parsedAmount == effectiveShortfall,
                                    enabled = !purchasing,
                                    onClick = { amountInput = effectiveShortfall.toString() },
                                    label = {
                                        Text(
                                            text = stringResource(
                                                UiComponentsR.string.buy_linden_exact_chip,
                                                LocaleFormatters.formatLinden(effectiveShortfall, locale = activeLocale),
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            softWrap = false,
                                        )
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("buy_linden_preset_exact"),
                                )
                            }
                            items(BuyLindenSheetLogic.SHORTFALL_ADD_PRESETS, key = { "add_$it" }) { delta ->
                                ThemedActionChip(
                                    enabled = !purchasing,
                                    onClick = {
                                        val base = parsedAmount ?: 0
                                        val next = (base + delta).coerceAtMost(BuyLindenSheetLogic.MAX_BUY_AMOUNT_LINDEN)
                                        amountInput = next.toString()
                                    },
                                    label = {
                                        Text(
                                            text = "+${LocaleFormatters.formatInteger(delta, locale = activeLocale)}",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            softWrap = false,
                                        )
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("buy_linden_preset_$delta"),
                                )
                            }
                        } else {
                            items(BuyLindenSheetLogic.STANDALONE_PRESETS, key = { "set_$it" }) { preset ->
                                ThemedChip(
                                    selected = parsedAmount == preset,
                                    enabled = !purchasing,
                                    onClick = { amountInput = preset.toString() },
                                    label = {
                                        Text(
                                            text = LocaleFormatters.formatLinden(preset, locale = activeLocale),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            softWrap = false,
                                        )
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("buy_linden_preset_$preset"),
                                )
                            }
                        }
                    }
                }

                // 3. Live Quote and Balance Card (using CommerceLedgerBreakdownCard)
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                ) {
                    Text(
                        text = stringResource(UiComponentsR.string.buy_linden_live_quote_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                    )
                    val estimatedCostText = when {
                        quoting -> stringResource(UiComponentsR.string.buy_linden_fetching_quote)

                        activeQuote != null -> stringResource(
                            UiComponentsR.string.buy_linden_usd_format,
                            BuyLindenSheetLogic.formatCentsToDollars(activeQuote!!.estimatedCostCents, locale = activeLocale),
                        )

                        else -> "—"
                    }
                    val currentBalanceText = currentBalance?.let {
                        LocaleFormatters.formatLinden(it, locale = activeLocale)
                    } ?: "—"
                    val projectedBalanceText = if (currentBalance != null && parsedAmount != null) {
                        LocaleFormatters.formatLinden(currentBalance + parsedAmount, locale = activeLocale)
                    } else {
                        "—"
                    }

                    CommerceLedgerBreakdownCard(
                        amountLabel = stringResource(UiComponentsR.string.buy_linden_estimated_cost_label),
                        amountValue = estimatedCostText,
                        amountTestTag = "buy_linden_estimated_cost",
                        currentBalanceLabel = stringResource(UiComponentsR.string.buy_linden_current_balance_label),
                        currentBalanceValue = currentBalanceText,
                        currentBalanceTestTag = "buy_linden_current_balance",
                        projectedBalanceLabel = stringResource(UiComponentsR.string.buy_linden_balance_after_label),
                        projectedBalanceValue = projectedBalanceText,
                        projectedBalanceTestTag = "buy_linden_projected_balance",
                        modifier = Modifier.testTag("buy_linden_quote_card"),
                    )
                }

                // 4. Billing or network error callout
                errorMessage?.let { err ->
                    BuyLindenErrorBanner(
                        errorMessage = err,
                        billingErrorUri = billingErrorUri,
                        canRetryQuote = !quoting && !purchasing && parsedAmount != null,
                        onOpenUrl = openUrl,
                        onRetryQuote = { quoteRetryNonce++ },
                    )
                }

                // 5. Billing disclosure
                val billingEntity = if (activeGrid.key == Grid.AGNI.key || activeGrid.key == Grid.ADITI.key) {
                    "Second Life"
                } else {
                    activeGrid.label.ifBlank { "this grid" }
                }
                Text(
                    text = stringResource(UiComponentsR.string.buy_linden_billing_disclosure, billingEntity),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = density.itemSpacing),
                )
            }
        }
    }
}

@Composable
private fun BuyLindenErrorBanner(
    errorMessage: String,
    billingErrorUri: String?,
    canRetryQuote: Boolean,
    onOpenUrl: (String) -> Boolean,
    onRetryQuote: () -> Unit,
) {
    val density = LocalLinkpointDensity.current
    val validatedBillingUri = billingErrorUri?.let {
        LoginClient.sanitizeOptionalHttpsUrl(it).takeIf { safe -> safe.isNotEmpty() }
    }
    ThemedInlineStatusBanner(
        message = errorMessage,
        tone = StatusBadgeTone.ERROR,
        icon = LinkpointIcons.Status.Warning,
        liveRegionMode = LiveRegionMode.Assertive,
        modifier = Modifier.testTag("buy_linden_error_banner"),
        bottomAction = if (validatedBillingUri != null) {
            {
                ThemedButton(
                    onClick = {
                        val _ = onOpenUrl(validatedBillingUri)
                    },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("buy_linden_billing_url_button"),
                ) {
                    Text(stringResource(UiComponentsR.string.buy_linden_configure_billing))
                    Spacer(Modifier.width(density.itemSpacing))
                    Icon(
                        imageVector = LinkpointIcons.Action.OpenExternal,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        } else if (canRetryQuote) {
            {
                ThemedButton(
                    onClick = onRetryQuote,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("buy_linden_retry_quote_button"),
                ) {
                    Text(stringResource(UiComponentsR.string.buy_linden_retry_quote))
                }
            }
        } else {
            null
        },
    )
}
