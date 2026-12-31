package app.linkpoint.viewer.ui

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.McpAuditActor
import app.linkpoint.core.mcp.McpAuditDecision
import app.linkpoint.core.mcp.McpAuditEvent
import app.linkpoint.core.mcp.McpKillSwitchSource
import app.linkpoint.core.mcp.McpPermissionProfile
import app.linkpoint.viewer.McpBridgeService
import app.linkpoint.viewer.McpConnectionBlock
import app.linkpoint.viewer.McpConnectionReadinessProblem
import app.linkpoint.viewer.McpRuntime
import app.linkpoint.viewer.McpRuntimeFailureReason
import app.linkpoint.viewer.McpRuntimeStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class McpAuditLocalizationComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun localizedContext(base: Context, locale: Locale): Pair<Context, Configuration> {
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        return base.createConfigurationContext(config) to config
    }

    @Test
    fun auditEntriesAndFailureBannerUpdateImmediatelyWhenLocaleSwitches() {
        val app = RuntimeEnvironment.getApplication() as TestLinkpointApp
        val host = app.host

        // Populate in-memory typed audit entries and a typed failure status before rendering.
        host.applyMcpPermissionProfile(McpPermissionProfile.INTERACTIVE_ASK)
        host.triggerMcpKillSwitch(McpKillSwitchSource.WORLD_HUD)
        host.resetMcpKillSwitch()
        host.mcpPolicy.recordAuditEvent(
            actor = McpAuditActor.ExternalClient("Claude Desktop"),
            event = McpAuditEvent.ToolCall(
                toolName = "get_recent_chat",
                argumentsSummary = "",
            ),
            decision = McpAuditDecision.ALLOWED,
        )
        McpRuntime.updateStatus(McpRuntimeStatus.Failed(McpRuntimeFailureReason.BackgroundStartRestricted))

        var activeLocale by mutableStateOf(Locale.JAPANESE)

        composeRule.setContent {
            val (locContext, locConfig) = localizedContext(app, activeLocale)
            CompositionLocalProvider(
                LocalContext provides locContext,
                LocalConfiguration provides locConfig,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    McpControlCenterScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val (jaContext, _) = localizedContext(app, Locale.JAPANESE)
        val jaFailed = jaContext.getString(
            R.string.settings_mcp_control_center_status_failed,
            McpBridgeService.localizedFailureReason(jaContext, McpRuntimeFailureReason.BackgroundStartRestricted),
        )
        val jaKillSwitchActor = jaContext.getString(R.string.settings_mcp_kill_switch_source_world_hud)
        val jaKillSwitchSummary = jaContext.getString(R.string.settings_mcp_audit_summary_kill_switch_engaged)
        val jaNoArgs = jaContext.getString(R.string.settings_mcp_audit_no_arguments)

        composeRule.onNodeWithTag("mcp_control_center_list")
            .performScrollToNode(hasText(jaFailed, substring = true))
        composeRule.onNode(hasText(jaFailed, substring = true)).assertExists()

        // Scroll to the audit log entries at the bottom of the LazyColumn.
        composeRule.onNodeWithTag("mcp_control_center_list")
            .performScrollToNode(hasText("$jaKillSwitchActor — $jaKillSwitchSummary", substring = true))
        composeRule.onNode(hasText("$jaKillSwitchActor — $jaKillSwitchSummary", substring = true))
            .assertExists()
        // External wire client name stays verbatim while "(no arguments)" is localized.
        composeRule.onNodeWithTag("mcp_control_center_list")
            .performScrollToNode(hasText("Claude Desktop — $jaNoArgs", substring = true))
        composeRule.onNode(hasText("Claude Desktop — $jaNoArgs", substring = true))
            .assertExists()

        // Switch locale dynamically to German -> existing in-memory audit entries & failure banner re-render in German!
        activeLocale = Locale.GERMAN
        composeRule.waitForIdle()

        val (deContext, _) = localizedContext(app, Locale.GERMAN)
        val deFailed = deContext.getString(
            R.string.settings_mcp_control_center_status_failed,
            McpBridgeService.localizedFailureReason(deContext, McpRuntimeFailureReason.BackgroundStartRestricted),
        )
        val deKillSwitchActor = deContext.getString(R.string.settings_mcp_kill_switch_source_world_hud)
        val deKillSwitchSummary = deContext.getString(R.string.settings_mcp_audit_summary_kill_switch_engaged)
        val deNoArgs = deContext.getString(R.string.settings_mcp_audit_no_arguments)

        composeRule.onNodeWithTag("mcp_control_center_list")
            .performScrollToNode(hasText(deFailed, substring = true))
        composeRule.onNode(hasText(deFailed, substring = true)).assertExists()
        composeRule.onNodeWithTag("mcp_control_center_list")
            .performScrollToNode(hasText("$deKillSwitchActor — $deKillSwitchSummary", substring = true))
        composeRule.onNode(hasText("$deKillSwitchActor — $deKillSwitchSummary", substring = true))
            .assertExists()
        composeRule.onNodeWithTag("mcp_control_center_list")
            .performScrollToNode(hasText("Claude Desktop — $deNoArgs", substring = true))
        composeRule.onNode(hasText("Claude Desktop — $deNoArgs", substring = true))
            .assertExists()
    }

    @Test
    fun localizedConnectionBlockPreservesProtocolTokensAcrossLocales() {
        val app = RuntimeEnvironment.getApplication() as TestLinkpointApp
        val locales = listOf(Locale.JAPANESE, Locale.GERMAN, Locale.forLanguageTag("ar"))

        for (locale in locales) {
            val (ctx, _) = localizedContext(app, locale)
            val strings = localizedMcpConnectionBlockStrings(ctx)

            val relayBlock = McpConnectionBlock.build(
                transport = McpConnectionBlock.TRANSPORT_RELAY,
                endpointUrl = "wss://relay.example.org/relay/room?role=client",
                bearerToken = "tok-12345",
                serverRunning = false,
                extraProblems = setOf(McpConnectionReadinessProblem.RELAY_SCOPE_NOT_SELECTED),
                strings = strings,
            )
            assertFalse("Unexpected personal name in $locale relay block", relayBlock.contains("Joe", ignoreCase = true))
            assertTrue("Missing Relay prefix in $locale", relayBlock.contains("Relay: wss://relay.example.org/relay/room"))
            assertTrue("Missing Token prefix in $locale", relayBlock.contains("Token: tok-12345"))
            assertTrue("Missing ?role=client in $locale", relayBlock.contains("?role=client"))
            assertTrue("Missing Authorization: Bearer <Token> in $locale", relayBlock.contains("Authorization: Bearer <Token>"))
            assertTrue("Missing initialize in $locale", relayBlock.contains("initialize"))
            assertTrue("Missing tools/list in $locale", relayBlock.contains("tools/list"))
            assertTrue("Missing localized status prefix in $locale", relayBlock.contains(strings.statusNotReadyPrefix))
            assertTrue(
                "Missing localized relay scope problem in $locale",
                relayBlock.contains(strings.problemRelayScopeNotSelected),
            )

            val httpBlock = McpConnectionBlock.build(
                transport = McpConnectionBlock.TRANSPORT_HTTP,
                endpointUrl = "https://tunnel.example.org/mcp",
                bearerToken = "tok-12345",
                tlsFingerprintSha256 = "AA:BB",
                serverRunning = true,
                strings = strings,
            )
            assertTrue("Missing Transport line in $locale", httpBlock.contains("Transport: Streamable HTTP MCP"))
            assertTrue("Missing Endpoint line in $locale", httpBlock.contains("Endpoint: https://tunnel.example.org/mcp"))
            assertTrue("Missing Authorization line in $locale", httpBlock.contains("Authorization: Bearer tok-12345"))
            assertTrue("Missing TLS line in $locale", httpBlock.contains("TLS certificate SHA-256: AA:BB"))
            assertTrue("Missing 2025-03-26 in $locale", httpBlock.contains("2025-03-26"))
        }
    }
}
