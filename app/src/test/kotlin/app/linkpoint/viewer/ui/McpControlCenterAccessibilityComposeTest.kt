package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.McpAccessScope
import app.linkpoint.core.mcp.McpAuditActor
import app.linkpoint.core.mcp.McpAuditDecision
import app.linkpoint.core.mcp.McpAuditEvent
import app.linkpoint.core.mcp.McpKillSwitchSource
import app.linkpoint.viewer.McpRuntime
import app.linkpoint.viewer.McpRuntimeFailureReason
import app.linkpoint.viewer.McpRuntimeStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class McpControlCenterAccessibilityComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun allCardTitlesExposeHeadingSemantics() {
        val app = RuntimeEnvironment.getApplication() as TestLinkpointApp
        val host = app.host
        host.resetMcpKillSwitch()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                McpControlCenterScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val expectedCardTitleResIds = listOf(
            R.string.shell_mcp_agent_safety_kill_switch,
            R.string.quick_routines_section_title,
            R.string.settings_mcp_appfunctions_title,
            R.string.external_routine_intent_card_title,
            R.string.settings_mcp_control_center_mcp_server_internet_bridge,
            R.string.settings_mcp_control_center_approval_timeout_title,
            R.string.settings_mcp_control_center_quick_permission_profiles,
        )

        for (titleResId in expectedCardTitleResIds) {
            val titleText = app.getString(titleResId)
            val _ = composeRule.onNodeWithTag("mcp_control_center_list")
                .performScrollToNode(hasText(titleText))
            composeRule.waitForIdle()
            val node = composeRule.onNodeWithText(titleText).fetchSemanticsNode()
            assertNotNull(
                "Expected card title '$titleText' to expose heading semantics",
                node.config.getOrNull(SemanticsProperties.Heading),
            )
        }
    }

    @Test
    fun allCardTitlesRenderTerminalChromeWithUppercaseHeadingAndDecorativePrompt() {
        val app = RuntimeEnvironment.getApplication() as TestLinkpointApp
        val host = app.host
        host.resetMcpKillSwitch()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.TERMINAL,
            ) {
                McpControlCenterScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val expectedCardTitleResIds = listOf(
            R.string.shell_mcp_agent_safety_kill_switch,
            R.string.quick_routines_section_title,
            R.string.settings_mcp_appfunctions_title,
            R.string.external_routine_intent_card_title,
            R.string.settings_mcp_control_center_mcp_server_internet_bridge,
            R.string.settings_mcp_control_center_approval_timeout_title,
            R.string.settings_mcp_control_center_quick_permission_profiles,
        )

        for (titleResId in expectedCardTitleResIds) {
            val expectedUpper = app.getString(titleResId).uppercase(Locale.getDefault())
            val _ = composeRule.onNodeWithTag("mcp_control_center_list")
                .performScrollToNode(hasText(expectedUpper))
            composeRule.waitForIdle()

            val mergedNode = composeRule.onNode(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and hasText(expectedUpper),
            ).fetchSemanticsNode()
            val spokenTexts = mergedNode.config.getOrNull(SemanticsProperties.Text)
                .orEmpty()
                .map { it.text }
            assertEquals(listOf(expectedUpper), spokenTexts)
            assertFalse(
                "Decorative Terminal prompt must not leak into TalkBack text for '$expectedUpper'",
                spokenTexts.any { it.contains(">") },
            )

            val layouts = mutableListOf<TextLayoutResult>()
            val layoutAction = mergedNode.config[SemanticsActions.GetTextLayoutResult].action
            assertTrue("Expected GetTextLayoutResult on '$expectedUpper'", layoutAction?.invoke(layouts) == true)
            assertTrue("Expected TextLayoutResult on '$expectedUpper'", layouts.isNotEmpty())
            assertEquals(
                "Terminal heading '$expectedUpper' must apply 1.2.sp letter spacing",
                LayoutPacks.TERMINAL.headerLetterSpacing.sp,
                layouts.first().layoutInput.style.letterSpacing,
            )

            val unmergedHeading = composeRule.onNode(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                    hasAnyDescendant(hasText(expectedUpper)),
                useUnmergedTree = true,
            ).fetchSemanticsNode()
            val titleChild = unmergedHeading.children.firstOrNull { child ->
                child.config.getOrNull(SemanticsProperties.Text)?.any { it.text == expectedUpper } == true
            }
            val promptChild = unmergedHeading.children.firstOrNull { child ->
                child.config.getOrNull(SemanticsProperties.Text) == null &&
                    child.boundsInRoot.width > 0f &&
                    child.boundsInRoot.height > 0f
            }
            assertNotNull("Expected title text child inside ThemedSectionTitle for '$expectedUpper'", titleChild)
            assertNotNull("Expected decorative '>' prompt child inside ThemedSectionTitle for '$expectedUpper'", promptChild)
            assertTrue(
                "Expected decorative '>' prompt to render before title text for '$expectedUpper'",
                promptChild!!.boundsInRoot.right <= titleChild!!.boundsInRoot.left + 1f,
            )
        }
    }

    @Test
    fun statusTextsExposePoliteAndAssertiveLiveRegionsWithoutDuplicatingKillSwitchIcon() {
        val app = RuntimeEnvironment.getApplication() as TestLinkpointApp
        val host = app.host
        host.resetMcpKillSwitch()
        McpRuntime.updateStatus(McpRuntimeStatus.Stopped)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    McpControlCenterScreen(host = host)
                }
            }
            composeRule.waitForIdle()

            // Kill Switch ready -> Polite live region
            val _ = composeRule.onNodeWithTag("mcp_control_center_list")
                .performScrollToNode(hasTestTag("mcp_kill_switch_status_text"))
            composeRule.waitForIdle()
            val readyKillNode = composeRule.onNodeWithTag("mcp_kill_switch_status_text").fetchSemanticsNode()
            assertEquals(
                LiveRegionMode.Polite,
                readyKillNode.config.getOrNull(SemanticsProperties.LiveRegion),
            )

            // AppFunctions normal -> Polite live region
            val _ = composeRule.onNodeWithTag("mcp_control_center_list")
                .performScrollToNode(hasTestTag("mcp_app_functions_status_text"))
            composeRule.waitForIdle()
            val normalAppFunctionsNode = composeRule.onNodeWithTag("mcp_app_functions_status_text").fetchSemanticsNode()
            assertEquals(
                LiveRegionMode.Polite,
                normalAppFunctionsNode.config.getOrNull(SemanticsProperties.LiveRegion),
            )

            // Server stopped -> Polite live region
            val _ = composeRule.onNodeWithTag("mcp_control_center_list")
                .performScrollToNode(hasTestTag("mcp_server_status_text"))
            composeRule.waitForIdle()
            val stoppedServerNode = composeRule.onNodeWithTag("mcp_server_status_text").fetchSemanticsNode()
            assertEquals(
                LiveRegionMode.Polite,
                stoppedServerNode.config.getOrNull(SemanticsProperties.LiveRegion),
            )

            // Server failed -> Assertive live region
            McpRuntime.updateStatus(McpRuntimeStatus.Failed(McpRuntimeFailureReason.BackgroundStartRestricted))
            composeRule.waitForIdle()
            val failedServerNode = composeRule.onNodeWithTag("mcp_server_status_text").fetchSemanticsNode()
            assertEquals(
                LiveRegionMode.Assertive,
                failedServerNode.config.getOrNull(SemanticsProperties.LiveRegion),
            )

            // Engage Kill Switch -> Assertive live region on both Kill Switch and AppFunctions status text
            host.triggerMcpKillSwitch(McpKillSwitchSource.CONTROL_CENTER)
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("mcp_control_center_list")
                .performScrollToNode(hasTestTag("mcp_kill_switch_status_text"))
            composeRule.waitForIdle()
            val engagedKillNode = composeRule.onNodeWithTag("mcp_kill_switch_status_text").fetchSemanticsNode()
            assertEquals(
                LiveRegionMode.Assertive,
                engagedKillNode.config.getOrNull(SemanticsProperties.LiveRegion),
            )
            // Ensure the assertive live region does not duplicate the sibling icon's contentDescription.
            val iconCd = app.getString(R.string.shell_mcp_kill_switch_engaged_cd)
            val killStatusText = engagedKillNode.config.getOrNull(SemanticsProperties.Text)
                ?.joinToString(" ") { it.text }
                .orEmpty()
            val killStatusCd = engagedKillNode.config.getOrNull(SemanticsProperties.ContentDescription)
                ?.joinToString(" ")
                .orEmpty()
            assertFalse(
                "Kill-switch live region must not duplicate icon contentDescription",
                killStatusText.contains(iconCd) || killStatusCd.contains(iconCd),
            )

            val _ = composeRule.onNodeWithTag("mcp_control_center_list")
                .performScrollToNode(hasTestTag("mcp_app_functions_status_text"))
            composeRule.waitForIdle()
            val killedAppFunctionsNode = composeRule.onNodeWithTag("mcp_app_functions_status_text").fetchSemanticsNode()
            assertEquals(
                LiveRegionMode.Assertive,
                killedAppFunctionsNode.config.getOrNull(SemanticsProperties.LiveRegion),
            )
        } finally {
            host.resetMcpKillSwitch()
            McpRuntime.updateStatus(McpRuntimeStatus.Stopped)
        }
    }

    @Test
    fun maskedTokensExposeAccessibleContentDescriptionsAndClearOverrideWhenRevealed() {
        val app = RuntimeEnvironment.getApplication() as TestLinkpointApp
        val host = app.host
        host.setMcpAccessScope(McpAccessScope.INTERNET_RELAY)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    McpControlCenterScreen(host = host)
                }
            }
            composeRule.waitForIdle()

            val expectedBearerHiddenCd = app.getString(R.string.settings_mcp_control_center_bearer_token_hidden_cd)
            val expectedRelayHiddenCd = app.getString(R.string.settings_mcp_control_center_relay_token_hidden_cd)

            val _ = composeRule.onNodeWithTag("mcp_control_center_list")
                .performScrollToNode(hasTestTag("mcp_bearer_token_value"))
            composeRule.waitForIdle()
            val maskedBearerNode = composeRule.onNodeWithTag("mcp_bearer_token_value").fetchSemanticsNode()
            assertEquals(
                listOf(expectedBearerHiddenCd),
                maskedBearerNode.config.getOrNull(SemanticsProperties.ContentDescription),
            )

            val _ = composeRule.onNodeWithTag("mcp_control_center_list")
                .performScrollToNode(hasTestTag("mcp_relay_token_value"))
            composeRule.waitForIdle()
            val maskedRelayNode = composeRule.onNodeWithTag("mcp_relay_token_value").fetchSemanticsNode()
            assertEquals(
                listOf(expectedRelayHiddenCd),
                maskedRelayNode.config.getOrNull(SemanticsProperties.ContentDescription),
            )

            // Reveal tokens -> hidden contentDescription override clears and actual token text is exposed.
            scrollNodeIntoViewport("mcp_control_center_list", "mcp_reveal_token_button")
            val _ = composeRule.onNodeWithTag("mcp_reveal_token_button")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("mcp_control_center_list")
                .performScrollToNode(hasTestTag("mcp_bearer_token_value"))
            composeRule.waitForIdle()
            val revealedBearerNode = composeRule.onNodeWithTag("mcp_bearer_token_value").fetchSemanticsNode()
            assertNull(
                "Revealed bearer token should clear masked contentDescription override",
                revealedBearerNode.config.getOrNull(SemanticsProperties.ContentDescription),
            )
            assertEquals(
                host.mcpBearerToken.value,
                revealedBearerNode.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text },
            )

            val _ = composeRule.onNodeWithTag("mcp_control_center_list")
                .performScrollToNode(hasTestTag("mcp_relay_token_value"))
            composeRule.waitForIdle()
            val revealedRelayNode = composeRule.onNodeWithTag("mcp_relay_token_value").fetchSemanticsNode()
            assertNull(
                "Revealed relay token should clear masked contentDescription override",
                revealedRelayNode.config.getOrNull(SemanticsProperties.ContentDescription),
            )
            assertEquals(
                host.mcpRelayToken.value,
                revealedRelayNode.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text },
            )

            // Hide tokens again -> hidden contentDescription labels are restored.
            scrollNodeIntoViewport("mcp_control_center_list", "mcp_reveal_token_button")
            val _ = composeRule.onNodeWithTag("mcp_reveal_token_button")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()
            val reMaskedBearerNode = composeRule.onNodeWithTag("mcp_bearer_token_value").fetchSemanticsNode()
            assertEquals(
                listOf(expectedBearerHiddenCd),
                reMaskedBearerNode.config.getOrNull(SemanticsProperties.ContentDescription),
            )
        } finally {
            host.setMcpAccessScope(McpAccessScope.LOOPBACK)
        }
    }

    @Test
    fun reflowAt320dpAnd200PercentFontScaleKeepsTokenAndAuditActionsUnclipped() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val app = RuntimeEnvironment.getApplication() as TestLinkpointApp
        val host = app.host
        host.mcpPolicy.recordAuditEvent(
            actor = McpAuditActor.ExternalClient("ReflowAgent"),
            event = McpAuditEvent.ToolCall(
                toolName = "get_recent_chat",
                argumentsSummary = "limit=5",
            ),
            decision = McpAuditDecision.ALLOWED,
        )

        try {
            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        McpControlCenterScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            // Reveal and Rotate token buttons remain displayed, >= 48dp tall, and within 320dp width.
            scrollNodeIntoViewport("mcp_control_center_list", "mcp_rotate_token_button")
            val revealBounds = composeRule.onNodeWithTag("mcp_reveal_token_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()
            val rotateBounds = composeRule.onNodeWithTag("mcp_rotate_token_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Reveal Token right (${revealBounds.right}) to fit within 320dp",
                revealBounds.right <= 321.dp,
            )
            assertTrue(
                "Expected Rotate Token right (${rotateBounds.right}) to fit within 320dp",
                rotateBounds.right <= 321.dp,
            )

            // Live Audit Trail Clear button remains displayed, >= 48dp tall, and within 320dp width.
            scrollNodeIntoViewport("mcp_control_center_list", "mcp_clear_audit_button")
            val clearAuditBounds = composeRule.onNodeWithTag("mcp_clear_audit_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Clear Audit button right (${clearAuditBounds.right}) to fit within 320dp",
                clearAuditBounds.right <= 321.dp,
            )

            // Empty audit log still renders the Live Audit Trail heading cleanly.
            host.clearMcpAuditLog()
            composeRule.waitForIdle()
            val emptyAuditHeading = app.getString(R.string.shell_mcp_live_audit_trail, 0)
            val _ = composeRule.onNodeWithTag("mcp_control_center_list")
                .performScrollToNode(hasText(emptyAuditHeading))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText(emptyAuditHeading).assertIsDisplayed()
        } finally {
            host.clearMcpAuditLog()
        }
    }

    private fun scrollNodeIntoViewport(listTag: String, targetTag: String) {
        val _ = composeRule.onNodeWithTag(listTag).performScrollToNode(hasTestTag(targetTag))
        composeRule.waitForIdle()
        val viewportHeight = composeRule.onRoot().getUnclippedBoundsInRoot().height
        repeat(12) {
            val bounds = composeRule.onNodeWithTag(targetTag).getUnclippedBoundsInRoot()
            if (bounds.top >= 0.dp && bounds.bottom <= viewportHeight) return
            val _ = composeRule.onNodeWithTag(listTag).performTouchInput {
                if (bounds.bottom > viewportHeight) {
                    swipeUp(
                        startY = centerY + (height * 0.2f),
                        endY = centerY - (height * 0.2f),
                        durationMillis = 250L,
                    )
                } else {
                    swipeDown(
                        startY = centerY - (height * 0.2f),
                        endY = centerY + (height * 0.2f),
                        durationMillis = 250L,
                    )
                }
            }
            composeRule.waitForIdle()
        }
    }
}
