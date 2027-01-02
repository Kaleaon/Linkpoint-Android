package app.linkpoint.core.commerce

import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.XmlRpc
import app.linkpoint.core.net.EndpointBlockedException
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponseTooLargeException
import kotlinx.coroutines.CancellationException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.URI
import java.util.UUID
import java.util.concurrent.TimeoutException

/**
 * Parsed live quote returned by the grid's XML-RPC `getCurrencyQuote` endpoint (`currency.php`).
 *
 * [estimatedCostCents] is the grid-reported cost in minor currency units (US cents for Second Life,
 * e.g. `503` == `$5.03 USD`).
 */
data class CurrencyQuote(
    val currencyBuy: Int,
    val estimatedCostCents: Int,
    val estimatedLocalCostCents: Int? = null,
    val quoteId: String? = null,
)

/** Typed failure classification for [CurrencyQuoteResult.NetworkError] and [CurrencyPurchaseResult.NetworkError]. */
enum class CurrencyFailureReason {
    DISCONNECTED,
    SERVICE_UNAVAILABLE,
    INVALID_AMOUNT,
    INVALID_ENDPOINT,
    ENDPOINT_BLOCKED,
    TIMEOUT,
    NETWORK,
    RESPONSE_TOO_LARGE,
    REDIRECT_BLOCKED,
    HTTP_ERROR,
    INVALID_RESPONSE,
    UNKNOWN,
}

/** Result of an XML-RPC `getCurrencyQuote` request. */
sealed interface CurrencyQuoteResult {
    data class Success(val quote: CurrencyQuote) : CurrencyQuoteResult
    data class BillingError(val message: String, val errorUri: String? = null) : CurrencyQuoteResult
    data class NetworkError(
        val message: String,
        val reason: CurrencyFailureReason = CurrencyFailureReason.UNKNOWN,
        val cause: Throwable? = null,
    ) : CurrencyQuoteResult
}

/** Result of an XML-RPC `buyCurrency` request. */
sealed interface CurrencyPurchaseResult {
    data class Success(val currencyBought: Int, val estimatedCostCents: Int) : CurrencyPurchaseResult
    data class BillingError(val message: String, val errorUri: String? = null) : CurrencyPurchaseResult
    data class NetworkError(
        val message: String,
        val reason: CurrencyFailureReason = CurrencyFailureReason.UNKNOWN,
        val cause: Throwable? = null,
    ) : CurrencyPurchaseResult
}

/**
 * XML-RPC currency helper client implementing Second Life's `getCurrencyQuote` and `buyCurrency`
 * protocol (`indra/newview/llcurrencyuimanager.cpp`).
 *
 * Security invariants:
 * - Enforces strict HTTPS on Second Life (`AGNI` / `ADITI`) and all trusted Linden Lab hosts,
 *   never permitting cleartext `http://` regardless of caller flags.
 * - Permits cleartext `http://` on custom/OpenSim grids only when [allowCleartext] (backed by
 *   `Grid.allowCleartextCaps`) is explicitly enabled or when targeting a loopback host.
 * - Validates every endpoint against [EndpointPolicy] and sanitizes any returned `errorURI` to a
 *   strict public `https://` URL before surfacing it to the UI.
 * - Rejects HTTP 3xx redirects via [Http.requestNoRedirect] so `secureSessionId` is never
 *   forwarded across domains or downgraded to cleartext.
 * - Caps HTTP response size ([MAX_RESPONSE_BYTES]) and timeout ([DEFAULT_TIMEOUT_MS]).
 * - Never logs `secureSessionId`, billing messages, or payment tokens.
 */
class CurrencyClient(
    private val http: Http,
    private val endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
    private val timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    private val maxResponseBytes: Int = MAX_RESPONSE_BYTES,
) {
    /**
     * Fetches a live currency quote for [currencyBuy] L$ from [helperUri].
     */
    suspend fun getCurrencyQuote(
        helperUri: String,
        agentId: UUID,
        secureSessionId: UUID,
        currencyBuy: Int,
        allowCleartext: Boolean = false,
    ): CurrencyQuoteResult {
        if (currencyBuy <= 0) {
            return CurrencyQuoteResult.NetworkError(
                message = "Purchase amount must be greater than zero.",
                reason = CurrencyFailureReason.INVALID_AMOUNT,
            )
        }
        val endpoint = try {
            resolveCurrencyEndpoint(
                helperUri = helperUri,
                allowCleartext = allowCleartext,
                endpointPolicy = endpointPolicy,
            )
        } catch (e: EndpointBlockedException) {
            return CurrencyQuoteResult.NetworkError(
                message = e.message ?: "Currency helper endpoint blocked by policy.",
                reason = CurrencyFailureReason.ENDPOINT_BLOCKED,
                cause = e,
            )
        } catch (e: Exception) {
            return CurrencyQuoteResult.NetworkError(
                message = e.message ?: "Invalid currency helper URI.",
                reason = CurrencyFailureReason.INVALID_ENDPOINT,
                cause = e,
            )
        }

        val requestXml = XmlRpc.methodCall(
            METHOD_GET_CURRENCY_QUOTE,
            linkedMapOf(
                "agentId" to agentId.toString(),
                "secureSessionId" to secureSessionId.toString(),
                "currencyBuy" to currencyBuy,
                "estimatedCost" to 0,
            ),
        )

        val responseMap = when (val call = executeXmlRpc(endpoint, requestXml)) {
            is RpcCallOutcome.Parsed -> call.struct

            is RpcCallOutcome.Failure -> return CurrencyQuoteResult.NetworkError(
                message = call.message,
                reason = call.reason,
                cause = call.cause,
            )
        }

        return parseQuoteResponse(responseMap, requestedCurrencyBuy = currencyBuy)
    }

    /**
     * Submits a confirmed in-viewer currency purchase for [currencyBuy] L$ at the quoted
     * [estimatedCostCents] to [helperUri].
     */
    suspend fun buyCurrency(
        helperUri: String,
        agentId: UUID,
        secureSessionId: UUID,
        currencyBuy: Int,
        estimatedCostCents: Int,
        allowCleartext: Boolean = false,
    ): CurrencyPurchaseResult {
        if (currencyBuy <= 0) {
            return CurrencyPurchaseResult.NetworkError(
                message = "Purchase amount must be greater than zero.",
                reason = CurrencyFailureReason.INVALID_AMOUNT,
            )
        }
        if (estimatedCostCents < 0) {
            return CurrencyPurchaseResult.NetworkError(
                message = "Estimated cost must not be negative.",
                reason = CurrencyFailureReason.INVALID_AMOUNT,
            )
        }
        val endpoint = try {
            resolveCurrencyEndpoint(
                helperUri = helperUri,
                allowCleartext = allowCleartext,
                endpointPolicy = endpointPolicy,
            )
        } catch (e: EndpointBlockedException) {
            return CurrencyPurchaseResult.NetworkError(
                message = e.message ?: "Currency helper endpoint blocked by policy.",
                reason = CurrencyFailureReason.ENDPOINT_BLOCKED,
                cause = e,
            )
        } catch (e: Exception) {
            return CurrencyPurchaseResult.NetworkError(
                message = e.message ?: "Invalid currency helper URI.",
                reason = CurrencyFailureReason.INVALID_ENDPOINT,
                cause = e,
            )
        }

        val requestXml = XmlRpc.methodCall(
            METHOD_BUY_CURRENCY,
            linkedMapOf(
                "agentId" to agentId.toString(),
                "secureSessionId" to secureSessionId.toString(),
                "currencyBuy" to currencyBuy,
                "estimatedCost" to estimatedCostCents,
            ),
        )

        val responseMap = when (val call = executeXmlRpc(endpoint, requestXml)) {
            is RpcCallOutcome.Parsed -> call.struct

            is RpcCallOutcome.Failure -> return CurrencyPurchaseResult.NetworkError(
                message = call.message,
                reason = call.reason,
                cause = call.cause,
            )
        }

        return parseBuyResponse(
            struct = responseMap,
            requestedCurrencyBuy = currencyBuy,
            requestedCostCents = estimatedCostCents,
        )
    }

    private sealed interface RpcCallOutcome {
        data class Parsed(val struct: Map<*, *>) : RpcCallOutcome
        data class Failure(
            val message: String,
            val reason: CurrencyFailureReason = CurrencyFailureReason.UNKNOWN,
            val cause: Throwable? = null,
        ) : RpcCallOutcome
    }

    private suspend fun executeXmlRpc(endpoint: String, requestXml: String): RpcCallOutcome {
        val response = try {
            http.requestNoRedirect(
                method = "POST",
                url = endpoint,
                body = requestXml.toByteArray(Charsets.UTF_8),
                contentType = "text/xml",
                headers = mapOf("Accept" to "text/xml, application/xml"),
                timeoutMs = timeoutMs,
                maxResponseBytes = maxResponseBytes,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpResponseTooLargeException) {
            return RpcCallOutcome.Failure(
                message = "Currency helper response exceeded size limit.",
                reason = CurrencyFailureReason.RESPONSE_TOO_LARGE,
                cause = e,
            )
        } catch (e: EndpointBlockedException) {
            return RpcCallOutcome.Failure(
                message = e.message ?: "Currency helper endpoint blocked by policy.",
                reason = CurrencyFailureReason.ENDPOINT_BLOCKED,
                cause = e,
            )
        } catch (e: Exception) {
            val reason = if (
                e is SocketTimeoutException ||
                e is InterruptedIOException ||
                e is TimeoutException
            ) {
                CurrencyFailureReason.TIMEOUT
            } else {
                CurrencyFailureReason.NETWORK
            }
            return RpcCallOutcome.Failure(
                message = e.message ?: "Could not reach currency helper service.",
                reason = reason,
                cause = e,
            )
        }

        if (response.status in 300..399) {
            return RpcCallOutcome.Failure(
                message = "Blocked redirect from currency helper endpoint (HTTP ${response.status}).",
                reason = CurrencyFailureReason.REDIRECT_BLOCKED,
            )
        }
        if (!response.ok) {
            return RpcCallOutcome.Failure(
                message = "Currency helper returned HTTP ${response.status}.",
                reason = CurrencyFailureReason.HTTP_ERROR,
            )
        }

        val parsed = try {
            XmlRpc.parseResponse(response.text)
        } catch (e: XmlRpc.Fault) {
            return RpcCallOutcome.Failure(
                message = "Currency helper fault (${e.code}).",
                reason = CurrencyFailureReason.INVALID_RESPONSE,
                cause = e,
            )
        } catch (e: Exception) {
            return RpcCallOutcome.Failure(
                message = "Currency helper returned an invalid XML-RPC response.",
                reason = CurrencyFailureReason.INVALID_RESPONSE,
                cause = e,
            )
        }

        val struct = parsed as? Map<*, *>
            ?: return RpcCallOutcome.Failure(
                message = "Currency helper returned an unexpected payload.",
                reason = CurrencyFailureReason.INVALID_RESPONSE,
            )
        return RpcCallOutcome.Parsed(struct)
    }

    companion object {
        const val METHOD_GET_CURRENCY_QUOTE = "getCurrencyQuote"
        const val METHOD_BUY_CURRENCY = "buyCurrency"
        const val CURRENCY_ENDPOINT_FILE = "currency.php"
        const val DEFAULT_TIMEOUT_MS = 15_000
        const val MAX_RESPONSE_BYTES = 256 * 1024

        /**
         * Resolves [helperUri] to its `currency.php` endpoint and validates it against
         * [EndpointPolicy]. Trusted Second Life hosts (`AGNI`/`ADITI`) always require strict
         * `https://` regardless of [allowCleartext].
         */
        fun resolveCurrencyEndpoint(
            helperUri: String,
            allowCleartext: Boolean = false,
            endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
        ): String {
            val trimmed = helperUri.trim()
            if (trimmed.isEmpty()) {
                throw IllegalArgumentException("Currency helper URI is not configured for this grid.")
            }
            val parsedBase = EndpointPolicy.parseHttpUri(trimmed)
            val effectiveAllowCleartext = allowCleartext && !EndpointPolicy.isTrustedGridHost(parsedBase.host)
            val _ = EndpointPolicy.requireHttpsOrLoopback(
                rawUrl = trimmed,
                allowCleartext = effectiveAllowCleartext,
            )
            val resolvedUri = appendCurrencyPath(parsedBase)
            val resolvedString = resolvedUri.toASCIIString()
            val _ = EndpointPolicy.requireHttpsOrLoopback(
                rawUrl = resolvedString,
                allowCleartext = effectiveAllowCleartext,
            )
            val _ = endpointPolicy.validateUrl(resolvedString, allowUnresolvedHost = true)
            return resolvedString
        }

        private fun appendCurrencyPath(baseUri: URI): URI {
            val rawPath = baseUri.path.orEmpty()
            val normalizedPath = when {
                rawPath.endsWith("/$CURRENCY_ENDPOINT_FILE", ignoreCase = true) -> rawPath
                rawPath.equals(CURRENCY_ENDPOINT_FILE, ignoreCase = true) -> "/$CURRENCY_ENDPOINT_FILE"
                rawPath.isEmpty() -> "/$CURRENCY_ENDPOINT_FILE"
                rawPath.endsWith("/") -> "$rawPath$CURRENCY_ENDPOINT_FILE"
                else -> "$rawPath/$CURRENCY_ENDPOINT_FILE"
            }
            return URI(
                baseUri.scheme,
                null,
                baseUri.host,
                baseUri.port,
                normalizedPath,
                baseUri.query,
                null,
            )
        }

        internal fun parseQuoteResponse(
            struct: Map<*, *>,
            requestedCurrencyBuy: Int,
        ): CurrencyQuoteResult {
            if (!parseSuccessFlag(struct["success"])) {
                val message = parseErrorMessage(struct)
                val errorUri = sanitizeErrorUri(struct["errorURI"])
                return CurrencyQuoteResult.BillingError(message = message, errorUri = errorUri)
            }

            val currencyStruct = struct["currency"] as? Map<*, *> ?: struct
            val estimatedCost = parseIntField(currencyStruct["estimatedCost"])
                ?: return CurrencyQuoteResult.NetworkError(
                    message = "Currency quote did not include an estimated cost.",
                    reason = CurrencyFailureReason.INVALID_RESPONSE,
                )
            if (estimatedCost < 0) {
                return CurrencyQuoteResult.NetworkError(
                    message = "Currency quote returned an invalid cost.",
                    reason = CurrencyFailureReason.INVALID_RESPONSE,
                )
            }
            val quotedBuy = parseIntField(currencyStruct["currencyBuy"])
                ?.takeIf { it > 0 }
                ?: requestedCurrencyBuy
            val localCost = parseIntField(currencyStruct["estimatedLocalCost"])
            val quoteId = (currencyStruct["quoteId"] ?: struct["quoteId"])?.toString()?.takeIf { it.isNotBlank() }

            return CurrencyQuoteResult.Success(
                CurrencyQuote(
                    currencyBuy = quotedBuy,
                    estimatedCostCents = estimatedCost,
                    estimatedLocalCostCents = localCost,
                    quoteId = quoteId,
                ),
            )
        }

        internal fun parseBuyResponse(
            struct: Map<*, *>,
            requestedCurrencyBuy: Int,
            requestedCostCents: Int,
        ): CurrencyPurchaseResult {
            if (!parseSuccessFlag(struct["success"])) {
                val message = parseErrorMessage(struct)
                val errorUri = sanitizeErrorUri(struct["errorURI"])
                return CurrencyPurchaseResult.BillingError(message = message, errorUri = errorUri)
            }

            val currencyStruct = struct["currency"] as? Map<*, *> ?: struct
            val bought = parseIntField(currencyStruct["currencyBuy"])
                ?.takeIf { it > 0 }
                ?: requestedCurrencyBuy
            val cost = parseIntField(currencyStruct["estimatedCost"])
                ?.takeIf { it >= 0 }
                ?: requestedCostCents

            return CurrencyPurchaseResult.Success(
                currencyBought = bought,
                estimatedCostCents = cost,
            )
        }

        private fun parseSuccessFlag(value: Any?): Boolean = when (value) {
            is Boolean -> value
            is Int -> value != 0
            is Long -> value != 0L
            is String -> value.equals("true", ignoreCase = true) || value.trim() == "1"
            else -> false
        }

        private fun parseIntField(value: Any?): Int? = when (value) {
            is Int -> value
            is Long -> if (value in Int.MIN_VALUE..Int.MAX_VALUE) value.toInt() else null
            is Double -> if (value.isFinite() && value >= Int.MIN_VALUE && value <= Int.MAX_VALUE) value.toInt() else null
            is String -> value.trim().toIntOrNull()
            else -> null
        }

        private fun parseErrorMessage(struct: Map<*, *>): String {
            val raw = (struct["errorMessage"] ?: struct["message"])?.toString()?.trim().orEmpty()
            return raw.ifEmpty { "Currency request was declined by the grid." }
        }

        private fun sanitizeErrorUri(value: Any?): String? {
            val raw = value?.toString()?.trim().orEmpty()
            if (raw.isEmpty()) return null
            return LoginClient.sanitizeOptionalHttpsUrl(raw).takeIf { it.isNotEmpty() }
        }
    }
}
