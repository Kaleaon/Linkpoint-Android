package app.linkpoint.viewer

/** Typed readiness issues that prevent an MCP connection block from being immediately usable. */
enum class McpConnectionReadinessProblem {
    PLACEHOLDER_ENDPOINT,
    MISSING_BEARER_TOKEN,
    SERVER_NOT_STARTED,
    LOCAL_ONLY_ENDPOINT,
    RELAY_SCOPE_NOT_SELECTED,
}

/**
 * Localized user-facing prose for [McpConnectionBlock.build].
 * Protocol-critical field prefixes (`Relay:`, `Token:`, `Endpoint:`, `Authorization: Bearer`,
 * `Transport: Streamable HTTP MCP`, `TLS certificate SHA-256:`, `?role=client`, `initialize`,
 * `tools/list`, `2025-03-26`) remain intact across locales so external MCP clients parse reliably.
 */
data class McpConnectionBlockStrings(
    val relayHeader: String,
    val relayProtocolLine: String,
    val relayFooterLine: String,
    val httpHeader: String,
    val httpHowToConnectLine: String,
    val httpTokenLifecycleLine: String,
    val httpRulesLine: String,
    val statusReadyLine: String,
    val statusNotReadyPrefix: String,
    val problemPlaceholderEndpoint: String,
    val problemMissingBearerToken: String,
    val problemServerNotStarted: String,
    val problemLocalOnlyEndpoint: String,
    val problemRelayScopeNotSelected: String,
) {
    fun describeProblem(problem: McpConnectionReadinessProblem): String = when (problem) {
        McpConnectionReadinessProblem.PLACEHOLDER_ENDPOINT -> problemPlaceholderEndpoint
        McpConnectionReadinessProblem.MISSING_BEARER_TOKEN -> problemMissingBearerToken
        McpConnectionReadinessProblem.SERVER_NOT_STARTED -> problemServerNotStarted
        McpConnectionReadinessProblem.LOCAL_ONLY_ENDPOINT -> problemLocalOnlyEndpoint
        McpConnectionReadinessProblem.RELAY_SCOPE_NOT_SELECTED -> problemRelayScopeNotSelected
    }

    companion object {
        val ENGLISH: McpConnectionBlockStrings = McpConnectionBlockStrings(
            relayHeader = "MCP connection \u2014 Linkpoint",
            relayProtocolLine = "Protocol: MCP JSON-RPC 2.0 over WebSocket. Connect with " +
                "?role=client and Authorization: Bearer <Token>. Valid " +
                "only while MCP controls are switched on in Linkpoint " +
                "on this device; switching off revokes it.",
            relayFooterLine = "Send initialize first, then tools/list. Per-tool " +
                "permissions and approval prompts on this device still " +
                "apply; the Emergency Kill Switch stops everything. " +
                "Treat the token like a password: do not share or log it.",
            httpHeader = "Linkpoint MCP connection - paste this whole block to any agent",
            httpHowToConnectLine = "How to connect: POST JSON-RPC 2.0 to the endpoint with the " +
                "Authorization header above. Send an MCP initialize " +
                "request first (protocol 2025-03-26), then tools/list.",
            httpTokenLifecycleLine = "The Bearer token is fresh every time MCP is switched on; " +
                "switching MCP off revokes this block.",
            httpRulesLine = "Rules: this only works while MCP is enabled in Linkpoint. Tool " +
                "permissions and approval prompts on this device may apply; " +
                "the Emergency Kill Switch stops everything. Treat the " +
                "token like a password: do not share or log it.",
            statusReadyLine = "Status: READY",
            statusNotReadyPrefix = "Status: NOT READY YET - ",
            problemPlaceholderEndpoint = "the endpoint below is still a placeholder - in Linkpoint, " +
                "pick an access scope and set a real URL first",
            problemMissingBearerToken = "no Bearer token is loaded yet - reopen the MCP Control Center",
            problemServerNotStarted = "the MCP server is not started yet - start it in the MCP Control Center",
            problemLocalOnlyEndpoint = "this endpoint is only reachable on this device or home Wi-Fi, " +
                "not over the internet - select the Internet WSS Relay " +
                "scope (device dials out to the relay, no PC needed) or a " +
                "public https tunnel",
            problemRelayScopeNotSelected = "select the Internet WSS Relay scope in Linkpoint so " +
                "this device connects out to this relay address",
        )
    }
}

/**
 * One plain copy-paste block that connects any MCP agent to Linkpoint.
 *
 * Honesty rules, pinned by McpConnectionBlockTest:
 * - A placeholder endpoint (the example.com / <wifi-ip> stand-ins the
 *   screen shows before a scope is configured) yields a NOT READY
 *   block that says what to fix first, instead of a confident-looking
 *   block that can never connect.
 * - A stopped server or a missing token is likewise NOT READY, with
 *   the reason named; the configured values still ride along so the
 *   same paste works once the server starts.
 * - Tokens are only ever the MCP Bearer / relay registration tokens
 *   the screen already exposes for copying. No account credentials,
 *   session keys, or grid passwords ever enter this block.
 */
object McpConnectionBlock {

    /** Transport wording for the Internet WSS relay scope. */
    const val TRANSPORT_RELAY: String = "Internet WSS relay (websocket)"

    /** Transport wording for the direct Streamable HTTP scopes. */
    const val TRANSPORT_HTTP: String = "Streamable HTTP (MCP 2025-03-26)"

    private val PLACEHOLDER_MARKERS = listOf(
        "example.com",
        "<wifi-ip>",
        "your-relay",
        "your-tunnel",
    )

    /**
     * True when [endpointUrl] is one of the screen's stand-in values
     * rather than an address an agent could actually reach.
     */
    fun isPlaceholderEndpoint(endpointUrl: String): Boolean {
        val url = endpointUrl.trim().lowercase()
        return url.isBlank() || PLACEHOLDER_MARKERS.any { it in url }
    }

    /**
     * True when [endpointUrl] can only be reached from this device or
     * the home Wi-Fi (loopback / private LAN / .local), never from
     * the internet.
     */
    fun isLocalOnlyEndpoint(endpointUrl: String): Boolean {
        val host = endpointUrl.trim().lowercase()
            .substringAfter("://", "")
            .substringBefore("/")
            .substringBefore(":")
            .removeSurrounding("[", "]")
        if (host.isBlank()) return false
        if (host == "localhost" || host.endsWith(".local")) return true
        val parts = host.split(".").mapNotNull { it.toIntOrNull() }
        if (parts.size != 4) return false
        return parts[0] == 127 || parts[0] == 10 ||
            (parts[0] == 192 && parts[1] == 168) ||
            (parts[0] == 172 && parts[1] in 16..31) ||
            (parts[0] == 169 && parts[1] == 254)
    }

    /**
     * The internet address an agent dials for a stored app relay URL:
     * same relay room, client role. The device dials out to the relay
     * (role=app), so no inbound port, PC, or bridge is involved.
     */
    fun clientRelayEndpoint(appRelayUrl: String): String {
        val url = appRelayUrl.trim()
        return when {
            "role=app" in url -> url.replace("role=app", "role=client")
            "role=client" in url -> url
            "?" in url -> "$url&role=client"
            else -> "$url?role=client"
        }
    }

    /** Evaluates the ordered list of typed readiness problems for the given connection configuration. */
    fun readinessProblems(
        endpointUrl: String,
        bearerToken: String,
        serverRunning: Boolean,
        extraProblems: Set<McpConnectionReadinessProblem> = emptySet(),
    ): List<McpConnectionReadinessProblem> {
        val endpoint = endpointUrl.trim()
        val token = bearerToken.trim()
        return buildList {
            if (isPlaceholderEndpoint(endpoint)) {
                add(McpConnectionReadinessProblem.PLACEHOLDER_ENDPOINT)
            }
            if (token.isBlank()) {
                add(McpConnectionReadinessProblem.MISSING_BEARER_TOKEN)
            }
            if (!serverRunning) {
                add(McpConnectionReadinessProblem.SERVER_NOT_STARTED)
            }
            if (isLocalOnlyEndpoint(endpoint)) {
                add(McpConnectionReadinessProblem.LOCAL_ONLY_ENDPOINT)
            }
            for (extra in extraProblems) {
                if (extra !in this) {
                    add(extra)
                }
            }
        }
    }

    /**
     * Builds the paste-ready block. [relayToken] is never emitted in the client block;
     * [tlsFingerprintSha256] is included only when present.
     */
    fun build(
        transport: String,
        endpointUrl: String,
        bearerToken: String,
        relayToken: String? = null,
        tlsFingerprintSha256: String? = null,
        serverRunning: Boolean,
        extraProblems: Set<McpConnectionReadinessProblem> = emptySet(),
        strings: McpConnectionBlockStrings = McpConnectionBlockStrings.ENGLISH,
    ): String {
        val endpoint = endpointUrl.trim()
        val token = bearerToken.trim()
        val _ = relayToken
        val fingerprint = tlsFingerprintSha256?.trim().orEmpty()
        val isRelay = transport == TRANSPORT_RELAY

        val problems = readinessProblems(
            endpointUrl = endpoint,
            bearerToken = token,
            serverRunning = serverRunning,
            extraProblems = extraProblems,
        ).map(strings::describeProblem)

        return buildString {
            if (isRelay) {
                appendLine(strings.relayHeader)
                appendLine("Relay: ${endpoint.substringBefore("?")}")
                if (token.isNotBlank()) {
                    appendLine("Token: $token")
                }
                appendLine(strings.relayProtocolLine)
                if (problems.isEmpty()) {
                    appendLine(strings.statusReadyLine)
                } else {
                    appendLine(strings.statusNotReadyPrefix + problems.joinToString("; "))
                }
                appendLine(strings.relayFooterLine)
                return@buildString
            }
            appendLine(strings.httpHeader)
            if (problems.isEmpty()) {
                appendLine(strings.statusReadyLine)
            } else {
                appendLine(strings.statusNotReadyPrefix + problems.joinToString("; "))
            }
            appendLine("Transport: Streamable HTTP MCP")
            appendLine("Endpoint: $endpoint")
            if (token.isNotBlank()) {
                appendLine("Authorization: Bearer $token")
            }
            if (fingerprint.isNotBlank()) {
                appendLine("TLS certificate SHA-256: $fingerprint")
            }
            appendLine(strings.httpHowToConnectLine)
            appendLine(strings.httpTokenLifecycleLine)
            appendLine(strings.httpRulesLine)
        }.trimEnd()
    }
}
