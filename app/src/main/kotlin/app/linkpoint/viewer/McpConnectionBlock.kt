package app.linkpoint.viewer

/**
 * One plain copy-paste block that connects any MCP agent to Linkpoint
 * (Joe, Dec 18, 2026: "Make the connection a copy paste bit. Nothing
 * complicated" and "Do the same for linkpoint and any agent ability").
 *
 * The MCP Control Center already had separate copy buttons for the URL,
 * the Bearer token, the relay token, the TLS fingerprint, and a client
 * JSON snippet. That is five pieces an agent (or Joe, on a keypad) has
 * to assemble correctly. This builds the single block Joe asked for:
 * paste the whole thing to any agent and it has the transport, the
 * endpoint, the credentials, and how to speak to the server.
 *
 * Honesty rules, pinned by McpConnectionBlockTest:
 * - A placeholder endpoint (the example.com / <wifi-ip> stand-ins the
 *   screen shows before Joe configures a scope) yields a NOT READY
 *   block that says what to fix first, instead of a confident-looking
 *   block that can never connect.
 * - A stopped server or a missing token is likewise NOT READY, with
 *   the reason named; the configured values still ride along so the
 *   same paste works once Joe starts the server.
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
     * Builds the paste-ready block. [relayToken] is included only for
     * the relay transport; [tlsFingerprintSha256] only when present.
     */
    fun build(
        transport: String,
        endpointUrl: String,
        bearerToken: String,
        relayToken: String? = null,
        tlsFingerprintSha256: String? = null,
        serverRunning: Boolean,
    ): String {
        val endpoint = endpointUrl.trim()
        val token = bearerToken.trim()
        val relay = relayToken?.trim().orEmpty()
        val fingerprint = tlsFingerprintSha256?.trim().orEmpty()
        val isRelay = transport == TRANSPORT_RELAY

        val problems = buildList {
            if (isPlaceholderEndpoint(endpoint)) {
                add(
                    "the endpoint below is still a placeholder - in Linkpoint, " +
                        "pick an access scope and set a real URL first",
                )
            }
            if (token.isBlank()) {
                add("no Bearer token is loaded yet - reopen the MCP Control Center")
            }
            if (isRelay && relay.isBlank()) {
                add("no relay registration token is loaded yet - reopen the MCP Control Center")
            }
            if (!serverRunning) {
                add("the MCP server is not started yet - start it in the MCP Control Center")
            }
        }

        return buildString {
            appendLine("Linkpoint MCP connection - paste this whole block to any agent")
            if (problems.isEmpty()) {
                appendLine("Status: READY")
            } else {
                appendLine("Status: NOT READY YET - " + problems.joinToString("; "))
            }
            appendLine("Transport: $transport")
            appendLine("Endpoint: $endpoint")
            if (token.isNotBlank()) {
                appendLine("Authorization: Bearer $token")
            }
            if (isRelay && relay.isNotBlank()) {
                appendLine("Relay registration token: $relay")
            }
            if (fingerprint.isNotBlank()) {
                appendLine("TLS certificate SHA-256: $fingerprint")
            }
            appendLine()
            if (isRelay) {
                appendLine(
                    "How to connect: open the websocket relay endpoint with header " +
                        "\"Authorization: Bearer <relay registration token>\", then send " +
                        "MCP JSON-RPC frames in the relay envelope carrying the Bearer " +
                        "token above. Start with initialize, then tools/list.",
                )
            } else {
                appendLine(
                    "How to connect: POST MCP JSON-RPC (Streamable HTTP, protocol " +
                        "2025-03-26) to the endpoint with the Authorization header " +
                        "above. Start with initialize, then tools/list.",
                )
            }
            appendLine(
                "Rules: this only works while MCP is enabled in Linkpoint. Tool " +
                    "calls follow the on-phone permission settings and may wait for " +
                    "Joe to approve them on the device; the kill switch stops " +
                    "everything immediately. Treat the tokens as passwords - do " +
                    "not share or log them.",
            )
        }.trimEnd()
    }
}
