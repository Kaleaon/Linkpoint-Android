package app.linkpoint.core

import app.linkpoint.core.commerce.CurrencyClient
import app.linkpoint.core.commerce.CurrencyFailureReason
import app.linkpoint.core.commerce.CurrencyPurchaseResult
import app.linkpoint.core.commerce.CurrencyQuoteResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.CancellationException

internal suspend fun ViewerSession.getCurrencyQuoteImpl(
    helperUri: String,
    currencyBuy: Int,
    allowCleartext: Boolean,
): CurrencyQuoteResult {
    if (_state.value != ConnectionState.CONNECTED ||
        agentId == Messages.NULL_UUID ||
        secureSessionId == Messages.NULL_UUID
    ) {
        return CurrencyQuoteResult.NetworkError(
            message = "Connect to the grid before requesting a live currency quote.",
            reason = CurrencyFailureReason.DISCONNECTED,
        )
    }
    val client = CurrencyClient(http = http, endpointPolicy = endpointPolicy)
    return client.getCurrencyQuote(
        helperUri = helperUri,
        agentId = agentId,
        secureSessionId = secureSessionId,
        currencyBuy = currencyBuy,
        allowCleartext = allowCleartext,
    )
}

internal suspend fun ViewerSession.buyCurrencyImpl(
    helperUri: String,
    currencyBuy: Int,
    estimatedCostCents: Int,
    allowCleartext: Boolean,
): CurrencyPurchaseResult {
    if (_state.value != ConnectionState.CONNECTED ||
        agentId == Messages.NULL_UUID ||
        secureSessionId == Messages.NULL_UUID
    ) {
        return CurrencyPurchaseResult.NetworkError(
            message = "Connect to the grid before purchasing currency.",
            reason = CurrencyFailureReason.DISCONNECTED,
        )
    }
    val client = CurrencyClient(http = http, endpointPolicy = endpointPolicy)
    val result = client.buyCurrency(
        helperUri = helperUri,
        agentId = agentId,
        secureSessionId = secureSessionId,
        currencyBuy = currencyBuy,
        estimatedCostCents = estimatedCostCents,
        allowCleartext = allowCleartext,
    )
    if (result is CurrencyPurchaseResult.Success) {
        try {
            refreshBalanceImpl()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Purchase succeeded; balance will refresh on next simulator reply or manual refresh.
        }
    }
    return result
}
