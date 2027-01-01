package app.linkpoint.viewer.ui

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.McpCatalog
import app.linkpoint.core.mcp.McpPendingApproval
import app.linkpoint.core.mcp.McpToolCategory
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
class McpToolLocalizationComposeRobolectricTest {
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
    fun mcpControlCenterToolCardsAndChipSemanticsLocalizeAndUpdateOnLocaleSwitch() {
        val app = RuntimeEnvironment.getApplication() as TestLinkpointApp
        val host = app.host
        val targetTool = McpCatalog.TOOLS.first { it.name == "send_local_chat" }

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
        val jaTitle = LocalizedCommandPalette.localizedToolTitle(jaContext, targetTool.name, targetTool.title)
        val jaDescription = LocalizedCommandPalette.localizedToolDescription(jaContext, targetTool.name, targetTool.description)

        val _ = composeRule.onNodeWithTag("mcp_control_center_list")
            .performScrollToNode(hasTestTag("mcp_perm_${targetTool.name}_ask"))
        composeRule.waitForIdle()

        composeRule.onNode(hasText(jaTitle)).assertExists()
        composeRule.onNode(hasText(jaDescription)).assertExists()
        composeRule.onNode(hasText(targetTool.title)).assertDoesNotExist()
        composeRule.onNode(hasText(targetTool.description)).assertDoesNotExist()

        val jaChipCd = composeRule.onNodeWithTag("mcp_perm_${targetTool.name}_ask")
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString(" ")
            .orEmpty()
        assertTrue("Expected Japanese chip contentDescription to contain '$jaTitle', was '$jaChipCd'", jaChipCd.contains(jaTitle))
        assertFalse(
            "Expected Japanese chip contentDescription not to contain English '${targetTool.title}', was '$jaChipCd'",
            jaChipCd.contains(targetTool.title),
        )

        // Switch locale dynamically to German and confirm tool card and chip semantics update immediately.
        activeLocale = Locale.GERMAN
        composeRule.waitForIdle()

        val (deContext, _) = localizedContext(app, Locale.GERMAN)
        val deTitle = LocalizedCommandPalette.localizedToolTitle(deContext, targetTool.name, targetTool.title)
        val deDescription = LocalizedCommandPalette.localizedToolDescription(deContext, targetTool.name, targetTool.description)

        val _ = composeRule.onNodeWithTag("mcp_control_center_list")
            .performScrollToNode(hasTestTag("mcp_perm_${targetTool.name}_ask"))
        composeRule.waitForIdle()

        composeRule.onNode(hasText(deTitle)).assertExists()
        composeRule.onNode(hasText(deDescription)).assertExists()
        composeRule.onNode(hasText(jaTitle)).assertDoesNotExist()
        composeRule.onNode(hasText(targetTool.title)).assertDoesNotExist()

        val deChipCd = composeRule.onNodeWithTag("mcp_perm_${targetTool.name}_ask")
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString(" ")
            .orEmpty()
        assertTrue("Expected German chip contentDescription to contain '$deTitle', was '$deChipCd'", deChipCd.contains(deTitle))
        assertFalse(
            "Expected German chip contentDescription not to contain English '${targetTool.title}', was '$deChipCd'",
            deChipCd.contains(targetTool.title),
        )
    }

    @Test
    fun mcpApprovalOverlayCardLocalizesPromptAndTalkBackAlertsAndUpdatesOnLocaleSwitch() {
        val app = RuntimeEnvironment.getApplication() as TestLinkpointApp
        val targetTool = McpCatalog.TOOLS.first { it.name == "send_local_chat" }
        val now = System.currentTimeMillis()
        var pending by mutableStateOf(
            McpPendingApproval(
                id = "req-localize-1",
                clientName = "Claude Desktop",
                toolName = targetTool.name,
                toolTitle = targetTool.title,
                category = McpToolCategory.SOCIAL,
                argumentsSummary = """{"message":"hello"}""",
                createdAtMs = now - 45_000L,
                expiresAtMs = now + 15_000L,
                canApproveForSession = true,
            ),
        )
        var activeLocale by mutableStateOf(Locale.JAPANESE)

        composeRule.setContent {
            val (locContext, locConfig) = localizedContext(app, activeLocale)
            CompositionLocalProvider(
                LocalContext provides locContext,
                LocalConfiguration provides locConfig,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    McpApprovalOverlayCard(
                        pending = pending,
                        queueCount = 1,
                        onDecision = { _, _ -> },
                        onKillSwitch = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val (jaContext, _) = localizedContext(app, Locale.JAPANESE)
        val jaTitle = LocalizedCommandPalette.localizedToolTitle(jaContext, targetTool.name, targetTool.title)
        val jaExpectedPrompt = jaContext.getString(
            R.string.settings_mcp_hud_wants_to_run,
            pending.clientName,
            jaTitle,
            jaContext.getString(pending.category.labelRes()),
        )

        composeRule.onNode(hasText(jaExpectedPrompt)).assertExists()
        composeRule.onNode(hasText("${pending.toolName}: ${pending.argumentsSummary}")).assertExists()

        val jaRequestAlert = composeRule.onNodeWithTag("mcp_approval_live_alert")
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString(" ")
            .orEmpty()
        assertTrue("Expected Japanese request alert to contain '$jaTitle', was '$jaRequestAlert'", jaRequestAlert.contains(jaTitle))
        assertFalse(
            "Expected Japanese request alert not to contain English '${targetTool.title}', was '$jaRequestAlert'",
            jaRequestAlert.contains(targetTool.title),
        )

        val jaExpiryAlert = composeRule.onNodeWithTag("mcp_approval_expiry_warning")
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString(" ")
            .orEmpty()
        assertTrue("Expected Japanese expiry warning to contain '$jaTitle', was '$jaExpiryAlert'", jaExpiryAlert.contains(jaTitle))
        assertFalse(
            "Expected Japanese expiry warning not to contain English '${targetTool.title}', was '$jaExpiryAlert'",
            jaExpiryAlert.contains(targetTool.title),
        )

        // Extend deadline so the extension TalkBack status fires with the localized tool title.
        pending = pending.copy(expiresAtMs = System.currentTimeMillis() + 60_000L)
        composeRule.waitForIdle()

        val jaExtensionStatus = composeRule.onNodeWithTag("mcp_approval_extension_status")
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString(" ")
            .orEmpty()
        assertTrue(
            "Expected Japanese extension status to contain '$jaTitle', was '$jaExtensionStatus'",
            jaExtensionStatus.contains(jaTitle),
        )
        assertFalse(
            "Expected Japanese extension status not to contain English '${targetTool.title}', was '$jaExtensionStatus'",
            jaExtensionStatus.contains(targetTool.title),
        )

        // Switch locale dynamically to German -> visible prompt and request alert update immediately.
        activeLocale = Locale.GERMAN
        composeRule.waitForIdle()

        val (deContext, _) = localizedContext(app, Locale.GERMAN)
        val deTitle = LocalizedCommandPalette.localizedToolTitle(deContext, targetTool.name, targetTool.title)
        val deExpectedPrompt = deContext.getString(
            R.string.settings_mcp_hud_wants_to_run,
            pending.clientName,
            deTitle,
            deContext.getString(pending.category.labelRes()),
        )

        composeRule.onNode(hasText(deExpectedPrompt)).assertExists()
        composeRule.onNode(hasText(jaExpectedPrompt)).assertDoesNotExist()
        composeRule.onNode(hasText("${pending.toolName}: ${pending.argumentsSummary}")).assertExists()

        val deRequestAlert = composeRule.onNodeWithTag("mcp_approval_live_alert")
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString(" ")
            .orEmpty()
        assertTrue("Expected German request alert to contain '$deTitle', was '$deRequestAlert'", deRequestAlert.contains(deTitle))
        assertFalse(
            "Expected German request alert not to contain English '${targetTool.title}', was '$deRequestAlert'",
            deRequestAlert.contains(targetTool.title),
        )
    }
}
