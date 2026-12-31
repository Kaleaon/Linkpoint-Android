package app.linkpoint.viewer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpConnectionBlockTest {

    @Test
    fun readyHttpBlockCarriesEverythingAnAgentNeeds() {
        val block = McpConnectionBlock.build(
            transport = McpConnectionBlock.TRANSPORT_HTTP,
            endpointUrl = "https://tunnel.example.org/mcp",
            bearerToken = "bearer-1234567890",
            tlsFingerprintSha256 = "AA:BB:CC",
            serverRunning = true,
        )
        assertTrue(block.contains("Status: READY"))
        assertTrue(block.contains("Endpoint: https://tunnel.example.org/mcp"))
        assertTrue(block.contains("Authorization: Bearer bearer-1234567890"))
        assertTrue(block.contains("TLS certificate SHA-256: AA:BB:CC"))
        assertTrue(block.contains("initialize"))
        assertTrue(block.contains("tools/list"))
        assertFalse(block.contains("Relay registration token"))
    }

    @Test
    fun readyRelayBlockCarriesBothTokensAndEnvelopeNote() {
        val block = McpConnectionBlock.build(
            transport = McpConnectionBlock.TRANSPORT_RELAY,
            endpointUrl = "wss://relay.example.org/relay/room?role=client",
            bearerToken = "bearer-1234567890",
            relayToken = "relay-0987654321",
            serverRunning = true,
        )
        assertTrue(block.contains("Status: READY"))
        // Shared relay block spec: the per-enable client token rides as
        // "Token:" and the agent presents it as the Bearer credential at
        // relay upgrade; the relay registration token never enters the block.
        assertTrue(block.contains("Token: bearer-1234567890"))
        assertTrue(block.contains("Authorization: Bearer <Token>"))
        assertTrue(block.contains("Relay: wss://relay.example.org/relay/room"))
        assertFalse(block.contains("relay-0987654321"))
    }

    @Test
    fun placeholderEndpointIsNotReadyAndSaysWhy() {
        val block = McpConnectionBlock.build(
            transport = McpConnectionBlock.TRANSPORT_RELAY,
            endpointUrl = "wss://your-relay.example.com/mcp-relay",
            bearerToken = "bearer-1234567890",
            relayToken = "relay-0987654321",
            serverRunning = true,
        )
        assertTrue(block.contains("Status: NOT READY YET"))
        assertTrue(block.contains("placeholder"))
        assertFalse(block.contains("Status: READY"))
    }

    @Test
    fun stoppedServerIsNotReadyButKeepsConfiguredValues() {
        val block = McpConnectionBlock.build(
            transport = McpConnectionBlock.TRANSPORT_HTTP,
            endpointUrl = "http://127.0.0.1:8765/mcp",
            bearerToken = "bearer-1234567890",
            serverRunning = false,
        )
        assertTrue(block.contains("Status: NOT READY YET"))
        assertTrue(block.contains("not started yet"))
        assertTrue(block.contains("not over the internet"))
        assertTrue(block.contains("Endpoint: http://127.0.0.1:8765/mcp"))
        assertTrue(block.contains("Authorization: Bearer bearer-1234567890"))
    }

    @Test
    fun blankTokenIsNotReadyAndNeverPrintsAnEmptyBearerLine() {
        val block = McpConnectionBlock.build(
            transport = McpConnectionBlock.TRANSPORT_HTTP,
            endpointUrl = "http://127.0.0.1:8765/mcp",
            bearerToken = "  ",
            serverRunning = true,
        )
        assertTrue(block.contains("Status: NOT READY YET"))
        assertTrue(block.contains("no Bearer token"))
        assertFalse(block.contains("Authorization: Bearer"))
    }

    @Test
    fun lanEndpointIsNotReadyForInternetAgent() {
        val block = McpConnectionBlock.build(
            transport = McpConnectionBlock.TRANSPORT_HTTP,
            endpointUrl = "https://192.168.1.40:8765/mcp",
            bearerToken = "bearer-1234567890",
            serverRunning = true,
        )
        assertTrue(block.contains("Status: NOT READY YET"))
        assertTrue(block.contains("not over the internet"))
        assertTrue(block.contains("Internet WSS Relay"))
        assertTrue(McpConnectionBlock.isLocalOnlyEndpoint("http://127.0.0.1:8765/mcp"))
        assertTrue(McpConnectionBlock.isLocalOnlyEndpoint("https://10.0.0.5:8765/mcp"))
        assertFalse(McpConnectionBlock.isLocalOnlyEndpoint("wss://relay.example.org/relay/room"))
    }

    @Test
    fun clientRelayEndpointFlipsAppRoleToClient() {
        assertTrue(
            McpConnectionBlock.clientRelayEndpoint(
                "wss://relay.example.org/relay/room123?role=app",
            ) == "wss://relay.example.org/relay/room123?role=client",
        )
        assertTrue(
            McpConnectionBlock.clientRelayEndpoint(
                "wss://relay.example.org/relay/room123",
            ) == "wss://relay.example.org/relay/room123?role=client",
        )
    }

    @Test
    fun placeholderDetectionCoversScreenStandIns() {
        assertTrue(McpConnectionBlock.isPlaceholderEndpoint(""))
        assertTrue(McpConnectionBlock.isPlaceholderEndpoint("https://<wifi-ip>:8765/mcp"))
        assertTrue(McpConnectionBlock.isPlaceholderEndpoint("https://your-tunnel.example.com/mcp"))
        assertFalse(McpConnectionBlock.isPlaceholderEndpoint("http://127.0.0.1:8765/mcp"))
        assertFalse(McpConnectionBlock.isPlaceholderEndpoint("wss://relay.example.org/relay/room"))
    }

    @Test
    fun connectionBlocksNeverContainPersonalPhoneWording() {
        val relayBlock = McpConnectionBlock.build(
            transport = McpConnectionBlock.TRANSPORT_RELAY,
            endpointUrl = "wss://relay.example.org/relay/room?role=client",
            bearerToken = "bearer-1234567890",
            serverRunning = true,
        )
        val httpBlock = McpConnectionBlock.build(
            transport = McpConnectionBlock.TRANSPORT_HTTP,
            endpointUrl = "https://tunnel.example.org/mcp",
            bearerToken = "bearer-1234567890",
            serverRunning = true,
        )
        assertFalse(relayBlock.contains("Joe", ignoreCase = true))
        assertFalse(httpBlock.contains("Joe", ignoreCase = true))
        assertTrue(relayBlock.contains("on this device"))
    }

    @Test
    fun readinessProblemsReturnsTypedCodesIncludingExtraProblems() {
        val problems = McpConnectionBlock.readinessProblems(
            endpointUrl = "http://127.0.0.1:8765/mcp",
            bearerToken = "",
            serverRunning = false,
            extraProblems = setOf(McpConnectionReadinessProblem.RELAY_SCOPE_NOT_SELECTED),
        )
        assertTrue(McpConnectionReadinessProblem.MISSING_BEARER_TOKEN in problems)
        assertTrue(McpConnectionReadinessProblem.SERVER_NOT_STARTED in problems)
        assertTrue(McpConnectionReadinessProblem.LOCAL_ONLY_ENDPOINT in problems)
        assertTrue(McpConnectionReadinessProblem.RELAY_SCOPE_NOT_SELECTED in problems)
        assertFalse(McpConnectionReadinessProblem.PLACEHOLDER_ENDPOINT in problems)
    }

    @Test
    fun localizedStringsKeepProtocolTokensIntact() {
        val customStrings = McpConnectionBlockStrings(
            relayHeader = "MCP-Verbindung — Linkpoint",
            relayProtocolLine = "Protokoll: MCP JSON-RPC 2.0 über WebSocket mit ?role=client und Authorization: Bearer <Token>.",
            relayFooterLine = "Sende zuerst initialize, dann tools/list.",
            httpHeader = "Linkpoint-MCP-Verbindung",
            httpHowToConnectLine = "Verbinden: POST JSON-RPC 2.0, initialize (2025-03-26), tools/list.",
            httpTokenLifecycleLine = "Token erneuert sich bei jedem Start.",
            httpRulesLine = "Regeln gelten auf diesem Gerät.",
            statusReadyLine = "Status: BEREIT",
            statusNotReadyPrefix = "Status: NOCH NICHT BEREIT - ",
            problemPlaceholderEndpoint = "Platzhalter-Endpunkt",
            problemMissingBearerToken = "Bearer-Token fehlt",
            problemServerNotStarted = "Server nicht gestartet",
            problemLocalOnlyEndpoint = "Nur lokal erreichbar",
            problemRelayScopeNotSelected = "Relay-Bereich nicht gewählt",
        )

        val relayBlock = McpConnectionBlock.build(
            transport = McpConnectionBlock.TRANSPORT_RELAY,
            endpointUrl = "wss://relay.example.org/relay/room?role=client",
            bearerToken = "tok-xyz",
            serverRunning = false,
            extraProblems = setOf(McpConnectionReadinessProblem.RELAY_SCOPE_NOT_SELECTED),
            strings = customStrings,
        )
        assertTrue(relayBlock.contains("MCP-Verbindung — Linkpoint"))
        assertTrue(relayBlock.contains("Relay: wss://relay.example.org/relay/room"))
        assertTrue(relayBlock.contains("Token: tok-xyz"))
        assertTrue(relayBlock.contains("Status: NOCH NICHT BEREIT - Server nicht gestartet; Relay-Bereich nicht gewählt"))
        assertTrue(relayBlock.contains("?role=client"))
        assertTrue(relayBlock.contains("Authorization: Bearer <Token>"))
        assertTrue(relayBlock.contains("initialize"))
        assertTrue(relayBlock.contains("tools/list"))

        val httpBlock = McpConnectionBlock.build(
            transport = McpConnectionBlock.TRANSPORT_HTTP,
            endpointUrl = "https://tunnel.example.org/mcp",
            bearerToken = "tok-xyz",
            tlsFingerprintSha256 = "11:22:33",
            serverRunning = true,
            strings = customStrings,
        )
        assertTrue(httpBlock.contains("Linkpoint-MCP-Verbindung"))
        assertTrue(httpBlock.contains("Status: BEREIT"))
        assertTrue(httpBlock.contains("Transport: Streamable HTTP MCP"))
        assertTrue(httpBlock.contains("Endpoint: https://tunnel.example.org/mcp"))
        assertTrue(httpBlock.contains("Authorization: Bearer tok-xyz"))
        assertTrue(httpBlock.contains("TLS certificate SHA-256: 11:22:33"))
        assertTrue(httpBlock.contains("2025-03-26"))
    }
}
