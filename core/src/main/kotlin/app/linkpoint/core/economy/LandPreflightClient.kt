package app.linkpoint.core.economy

import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.XmlRpc
import app.linkpoint.core.model.LandMembershipUpgradeInfo
import app.linkpoint.core.model.LandPreflightResult
import app.linkpoint.core.model.LandPreflightState
import app.linkpoint.core.model.LandUseImpactInfo
import app.linkpoint.core.net.EndpointBlockedException
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponseTooLargeException
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import java.net.URI
import java.net.UnknownHostException
import java.util.UUID

/**
 * XML-RPC `buyLandPrep` preflight client targeting `<helperUri>landtool.php`, matching the
 * Official Second Life Viewer (`llfloaterbuyland.cpp:L652-L705`, `L836-L860`).
 *
 * Security invariants:
 * - Enforces strict `https://` and [EndpointPolicy] validation for Second Life (`AGNI` / `ADITI`)
 *   and all trusted Linden Lab hosts, with no cleartext fallback.
 * - Permits cleartext `http://` for custom or OpenSim grids only when [allowCleartext] is enabled
 *   (or for loopback endpoints under a local [EndpointPolicy]).
 * - Rejects HTTP 3xx redirects via [Http.requestNoRedirect] so `secureSessionId` is never
 *   forwarded across domains or downgraded to cleartext.
 * - Never logs or embeds `secureSessionId` in returned error messages.
 */
object LandPreflightClient {
    const val METHOD_BUY_LAND_PREP = "buyLandPrep"
    const val LANDTOOL_PATH = "landtool.php"
    const val DEFAULT_TIMEOUT_MS = 15_000
    const val MAX_RESPONSE_BYTES = 256 * 1024
    const val DEFAULT_SECOND_LIFE_MEMBERSHIP_URL = "https://secondlife.com/my/account/membership.php"

    /**
     * Resolve and validate the `<helperUri>landtool.php` endpoint URL against [endpointPolicy].
     *
     * Throws [EndpointBlockedException] or [IllegalArgumentException] when the endpoint violates
     * HTTPS, userinfo, or [EndpointPolicy] rules.
     */
    fun resolveEndpointUrl(
        helperUri: String,
        allowCleartext: Boolean = false,
        endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
    ): String {
        val trimmed = helperUri.trim()
        require(trimmed.isNotEmpty()) { "Helper URI is empty" }
        val baseUri = EndpointPolicy.requireHttpsOrLoopback(trimmed, allowCleartext = allowCleartext)
        if (baseUri.rawUserInfo != null || baseUri.userInfo != null) {
            throw EndpointBlockedException("Blocked helper URI containing userinfo")
        }
        val host = baseUri.host?.trim().orEmpty()
        if (host.isEmpty()) {
            throw EndpointBlockedException("Blocked helper URI missing host")
        }
        val scheme = baseUri.scheme.lowercase()
        if (EndpointPolicy.isTrustedGridHost(host) && scheme != "https") {
            throw EndpointBlockedException("Second Life helper URI requires HTTPS")
        }
        if (scheme == "http" && !allowCleartext && !EndpointPolicy.isLoopbackHost(host)) {
            throw EndpointBlockedException("Cleartext HTTP helper URI is not allowed for this grid")
        }
        try {
            val _ = endpointPolicy.resolveAndValidate(
                host,
                allowTrustedGridPrivateProxy = scheme == "https",
            )
        } catch (_: UnknownHostException) {
            // Defer unresolvable hostnames to the HTTP transport layer.
        }

        val currentPath = baseUri.rawPath.orEmpty()
        val resolvedPath = when {
            currentPath.lowercase().endsWith("/$LANDTOOL_PATH") -> currentPath
            currentPath.isEmpty() || currentPath == "/" -> "/$LANDTOOL_PATH"
            currentPath.endsWith("/") -> "$currentPath$LANDTOOL_PATH"
            else -> "$currentPath/$LANDTOOL_PATH"
        }
        return URI(
            scheme,
            null,
            host,
            baseUri.port,
            resolvedPath,
            null,
            null,
        ).toASCIIString()
    }

    /** Build the XML-RPC `buyLandPrep` request payload. */
    fun buildRequestXml(
        agentId: UUID,
        secureSessionId: UUID,
        language: String,
        billableArea: Int,
        currencyBuy: Int = 0,
    ): String {
        val normalizedLanguage = language.trim().ifEmpty { "en" }
        val params = linkedMapOf<String, Any?>(
            "agentId" to agentId.toString(),
            "secureSessionId" to secureSessionId.toString(),
            "language" to normalizedLanguage,
            "billableArea" to billableArea.coerceAtLeast(0),
            "currencyBuy" to currencyBuy.coerceAtLeast(0),
        )
        return XmlRpc.methodCall(METHOD_BUY_LAND_PREP, params)
    }

    /**
     * Execute a `buyLandPrep` XML-RPC preflight call against `<helperUri>landtool.php`.
     * Returns [LandPreflightState.NotApplicable] when [helperUri] is blank.
     */
    suspend fun preflight(
        http: Http,
        helperUri: String,
        allowCleartext: Boolean = false,
        endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
        agentId: UUID,
        secureSessionId: UUID,
        language: String = "en",
        billableArea: Int,
        currencyBuy: Int = 0,
        timeoutMs: Int = DEFAULT_TIMEOUT_MS,
        maxResponseBytes: Int = MAX_RESPONSE_BYTES,
    ): LandPreflightState {
        if (helperUri.isBlank()) {
            return LandPreflightState.NotApplicable
        }
        if (agentId == Messages.NULL_UUID || secureSessionId == Messages.NULL_UUID) {
            return LandPreflightState.Error("Session credentials are not ready for land preflight.")
        }
        val endpointUrl = try {
            resolveEndpointUrl(
                helperUri = helperUri,
                allowCleartext = allowCleartext,
                endpointPolicy = endpointPolicy,
            )
        } catch (e: EndpointBlockedException) {
            return LandPreflightState.Error(sanitizeErrorMessage(e.message, secureSessionId, "Blocked land preflight endpoint."))
        } catch (e: IllegalArgumentException) {
            return LandPreflightState.Error(sanitizeErrorMessage(e.message, secureSessionId, "Invalid land preflight endpoint."))
        }

        val fallbackUpgradeUrl = defaultMembershipUpgradeUrl(endpointUrl)
        val payload = buildRequestXml(
            agentId = agentId,
            secureSessionId = secureSessionId,
            language = language,
            billableArea = billableArea,
            currencyBuy = currencyBuy,
        ).toByteArray(Charsets.UTF_8)

        val response = try {
            withTimeout(timeoutMs.toLong().coerceAtLeast(1_000L)) {
                http.requestNoRedirect(
                    method = "POST",
                    url = endpointUrl,
                    body = payload,
                    contentType = "text/xml",
                    headers = mapOf("Accept" to "text/xml, application/xml"),
                    timeoutMs = timeoutMs,
                    maxResponseBytes = maxResponseBytes,
                )
            }
        } catch (e: TimeoutCancellationException) {
            return LandPreflightState.Error("Land tier preflight timed out.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpResponseTooLargeException) {
            return LandPreflightState.Error("Land preflight response exceeded maximum size (${e.maxBytes} bytes).")
        } catch (e: EndpointBlockedException) {
            return LandPreflightState.Error(sanitizeErrorMessage(e.message, secureSessionId, "Blocked land preflight connection."))
        } catch (e: Exception) {
            return LandPreflightState.Error(sanitizeErrorMessage(e.message, secureSessionId, "Could not reach land preflight service."))
        }

        if (response.status in 300..399) {
            return LandPreflightState.Error("Blocked redirect from land preflight endpoint (HTTP ${response.status}).")
        }
        if (!response.ok) {
            return LandPreflightState.Error("Land preflight service returned HTTP ${response.status}.")
        }

        return parseResponseXml(
            xml = response.text,
            fallbackUpgradeUrl = fallbackUpgradeUrl,
            secureSessionId = secureSessionId,
        )
    }

    /** Parse a `buyLandPrep` XML-RPC `<methodResponse>` into a typed [LandPreflightState]. */
    fun parseResponseXml(
        xml: String,
        fallbackUpgradeUrl: String = "",
        secureSessionId: UUID? = null,
    ): LandPreflightState {
        val parsed = try {
            XmlRpc.parseResponse(xml)
        } catch (e: XmlRpc.Fault) {
            return LandPreflightState.Error(
                sanitizeErrorMessage(e.text, secureSessionId, "Land preflight XML-RPC fault (${e.code})."),
            )
        } catch (e: Exception) {
            return LandPreflightState.Error(
                sanitizeErrorMessage(e.message, secureSessionId, "Invalid land preflight XML-RPC response."),
            )
        }

        @Suppress("UNCHECKED_CAST")
        val root = parsed as? Map<String, Any?>
            ?: return LandPreflightState.Error("Unexpected land preflight response format.")

        val success = parseXmlRpcBoolean(root["success"])
        val errorUri = LoginClient.sanitizeOptionalHttpsUrl(root["errorURI"]?.toString().orEmpty())
        if (!success) {
            val errorMsg = sanitizeErrorMessage(
                root["errorMessage"]?.toString(),
                secureSessionId,
                "Land preflight check failed.",
            )
            return LandPreflightState.Error(message = errorMsg, errorUrl = errorUri)
        }

        val membershipMap = asStringMap(root["membership"])
        val membershipUpgrade = parseXmlRpcBoolean(membershipMap?.get("upgrade"))
        val membershipAction = membershipMap?.get("action")?.toString()?.trim().orEmpty()
        val membershipPlans = parseMembershipPlanLabels(membershipMap?.get("levels"))
        val explicitUpgradeUrl = LoginClient.sanitizeOptionalHttpsUrl(
            membershipMap?.get("url")?.toString().orEmpty().ifBlank { errorUri },
        )
        val upgradeUrl = explicitUpgradeUrl.ifBlank {
            LoginClient.sanitizeOptionalHttpsUrl(fallbackUpgradeUrl)
        }

        val landUseMap = asStringMap(root["landUse"])
        val landUseUpgrade = parseXmlRpcBoolean(landUseMap?.get("upgrade"))
        val landUseAction = landUseMap?.get("action")?.toString()?.trim().orEmpty()

        return LandPreflightState.Ready(
            LandPreflightResult(
                membership = LandMembershipUpgradeInfo(
                    upgradeRequired = membershipUpgrade,
                    action = membershipAction,
                    planLabels = membershipPlans,
                    upgradeUrl = upgradeUrl,
                ),
                landUse = LandUseImpactInfo(
                    upgradeRequired = landUseUpgrade,
                    action = landUseAction,
                ),
            ),
        )
    }

    private fun defaultMembershipUpgradeUrl(endpointUrl: String): String {
        val host = runCatching { URI(endpointUrl).host }.getOrNull()
        return if (EndpointPolicy.isTrustedGridHost(host)) {
            DEFAULT_SECOND_LIFE_MEMBERSHIP_URL
        } else {
            ""
        }
    }

    private fun parseMembershipPlanLabels(rawLevels: Any?): List<String> {
        val list = rawLevels as? List<*> ?: return emptyList()
        return list.mapNotNull { entry ->
            when (entry) {
                is Map<*, *> -> {
                    val desc = entry["description"]?.toString()?.trim().orEmpty()
                    val id = entry["id"]?.toString()?.trim().orEmpty()
                    desc.ifEmpty { id }.takeIf { it.isNotEmpty() }
                }

                is String -> entry.trim().takeIf { it.isNotEmpty() }

                else -> null
            }
        }
    }

    private fun asStringMap(raw: Any?): Map<String, Any?>? {
        val map = raw as? Map<*, *> ?: return null
        val out = LinkedHashMap<String, Any?>(map.size)
        for ((k, v) in map) {
            if (k != null) {
                out[k.toString()] = v
            }
        }
        return out
    }

    private fun parseXmlRpcBoolean(raw: Any?): Boolean = when (raw) {
        is Boolean -> raw
        is Number -> raw.toInt() != 0
        is String -> raw.trim().equals("true", ignoreCase = true) || raw.trim() == "1"
        else -> false
    }

    private fun sanitizeErrorMessage(
        raw: String?,
        secureSessionId: UUID?,
        fallback: String,
    ): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return fallback
        val secret = secureSessionId?.toString().orEmpty()
        return if (secret.isNotEmpty() && trimmed.contains(secret, ignoreCase = true)) {
            trimmed.replace(secret, "<redacted>", ignoreCase = true)
        } else {
            trimmed
        }
    }
}
