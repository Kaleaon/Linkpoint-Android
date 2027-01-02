package app.linkpoint.viewer.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.ConferenceSession
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.PipBoyTerminalLogRow
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

/**
 * Behavioral Robolectric Compose tests verifying that [ConferenceConversationView] branches on
 * `look.isCommandPromptChrome` to render Pip-Boy terminal log rows via [PipBoyTerminalLogRow]
 * with contrast-verified timestamps, dyslexia-aware monospace typography, badges, search
 * highlights, RLVa redaction, and no inactive button role, while preserving the existing
 * [app.linkpoint.viewer.ui.components.ThemedCard] layout for non-Pip-Boy layout packs.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConferencePipBoyRowsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun collectSubtreeNodes(root: SemanticsNode): List<SemanticsNode> {
        val result = mutableListOf<SemanticsNode>()
        fun visit(node: SemanticsNode) {
            result += node
            node.children.forEach(::visit)
        }
        visit(root)
        return result
    }

    private fun textLayoutResultFor(node: SemanticsNode): TextLayoutResult? {
        val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action ?: return null
        val results = mutableListOf<TextLayoutResult>()
        val ok = action.invoke(results)
        return if (ok) results.firstOrNull() else null
    }

    private fun findTextLayoutContaining(root: SemanticsNode, substring: String): TextLayoutResult? {
        for (node in collectSubtreeNodes(root)) {
            val layout = textLayoutResultFor(node) ?: continue
            if (layout.layoutInput.text.text.contains(substring)) {
                return layout
            }
        }
        return null
    }

    private fun findNodeWithSemanticTextContaining(root: SemanticsNode, substring: String): SemanticsNode? {
        for (node in collectSubtreeNodes(root)) {
            val texts = node.config.getOrNull(SemanticsProperties.Text).orEmpty()
            if (texts.any { it.text.contains(substring) }) {
                return node
            }
        }
        return null
    }

    @Test
    fun conferenceConversationViewRendersPipBoyTerminalLogRowsWithMonospaceBadgesAndNoInactiveButtonRole() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setKeywordAlertsEnabled(true)
        host.setKeywordAlertsList("water chip")
        host.setKeywordAlertsWatchPrivateIm(true)

        val sessionId = UUID.randomUUID()
        val senderId = UUID.randomUUID()
        host.createContactSet(
            name = "Vault Crew",
            colorArgb = 0xFF33FF66L,
            notifyPresence = false,
            sortByOnline = false,
        )
        val setId = host.contactSetState.value.sets.first { it.name == "Vault Crew" }.id
        host.setContactSetMembers(setId, setOf(senderId))

        val conference = ConferenceSession(
            sessionId = sessionId,
            title = "Vault Ops",
            participantIds = setOf(senderId),
            participantNames = mapOf(senderId to "Overseer Vance"),
        )
        val entries = listOf(
            ConferenceChatEntry(
                id = 501L,
                sessionId = sessionId,
                fromId = senderId,
                fromName = "Overseer Vance",
                text = "Found a working water chip in sector 4.",
                timestampMs = 1_700_000_000_000L,
                outgoing = false,
            ),
            ConferenceChatEntry(
                id = 502L,
                sessionId = sessionId,
                fromId = null,
                fromName = "You",
                text = "Copy that, returning now.",
                timestampMs = 1_700_000_060_000L,
                outgoing = true,
            ),
        )

        var capturedMonoFont: FontFamily? = null
        var capturedTimestampLiveColor: Color? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.PIP_BOY,
                dyslexiaReadingModeEnabled = false,
            ) {
                val look = LocalLinkpointLook.current
                val lp = LocalLinkpoint.current
                capturedMonoFont = look.monoFontFamily
                capturedTimestampLiveColor = resolvePipBoyRuntimeContrastTokens(
                    colorScheme = MaterialTheme.colorScheme,
                    isLight = lp.isLight,
                    trackOutline = lp.trackOutline,
                    highContrast = look.highContrast,
                ).timestampLiveColor
                ConferenceConversationView(
                    host = host,
                    conference = conference,
                    entries = entries,
                    mutedIds = emptySet(),
                    knownNames = mapOf(senderId to "Overseer Vance"),
                    onBack = {},
                    onLeave = {},
                )
            }
        }
        composeRule.waitForIdle()

        val incomingRow = composeRule.onNodeWithTag("conference_message_row_501", useUnmergedTree = true)
        val _ = incomingRow.assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("conference_set_badge_501", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("conference_keyword_alert_badge_501", useUnmergedTree = true).assertIsDisplayed()

        val incomingNode = incomingRow.fetchSemanticsNode()
        assertEquals(
            app.getString(FeatureSocialR.string.chat_keyword_alert_state_a11y),
            incomingNode.config[SemanticsProperties.StateDescription],
        )

        // Non-interactive conference Pip-Boy rows must not expose an inactive button role or custom actions.
        assertNull(
            "Conference Pip-Boy row should not attach CustomActions when no action handler is wired",
            incomingNode.config.getOrNull(SemanticsActions.CustomActions),
        )
        val incomingSubtree = collectSubtreeNodes(incomingNode)
        assertTrue(
            "Conference Pip-Boy row should not announce an inactive Role.Button",
            incomingSubtree.none { it.config.getOrNull(SemanticsProperties.Role) == Role.Button },
        )

        // Body text uses look.monoFontFamily when dyslexia mode is off.
        val bodyLayout = findTextLayoutContaining(incomingNode, "water chip")
        assertNotNull("Expected TextLayoutResult for incoming conference body", bodyLayout)
        assertEquals(
            "Expected monospace font family on Pip-Boy conference body when dyslexia mode is off",
            capturedMonoFont,
            bodyLayout!!.layoutInput.style.fontFamily,
        )

        // Outgoing row renders PipBoyTerminalLogRow header with [HH:MM] timestamp placed before sender,
        // and PipBoyBracketedLabel strips brackets from semantics while preserving the time string.
        val outgoingRow = composeRule.onNodeWithTag("conference_message_row_502", useUnmergedTree = true)
        val _ = outgoingRow.assertIsDisplayed()
        val outgoingNode = outgoingRow.fetchSemanticsNode()
        val timestampNode = findNodeWithSemanticTextContaining(outgoingNode, ":")
        val senderNode = findNodeWithSemanticTextContaining(outgoingNode, "You")
        assertNotNull("Expected timestamp semantics node inside PipBoyTerminalLogRow", timestampNode)
        assertNotNull("Expected sender semantics node inside PipBoyTerminalLogRow", senderNode)
        assertTrue(
            "Expected PipBoyTerminalLogRow timestamp to render before sender name",
            timestampNode!!.boundsInRoot.left < senderNode!!.boundsInRoot.left,
        )
        assertEquals(0, composeRule.onAllNodesWithText("[", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("]", substring = true).fetchSemanticsNodes().size)
        assertNotNull("Expected non-null timestampLiveColor token", capturedTimestampLiveColor)
    }

    @Test
    fun conferenceConversationViewOmitsMonospaceBodyWhenDyslexiaReadingModeEnabledInPipBoy() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val sessionId = UUID.randomUUID()
        val senderId = UUID.randomUUID()
        val conference = ConferenceSession(
            sessionId = sessionId,
            title = "Reading Room",
            participantIds = setOf(senderId),
            participantNames = mapOf(senderId to "Scribe Elena"),
        )
        val entries = listOf(
            ConferenceChatEntry(
                id = 601L,
                sessionId = sessionId,
                fromId = senderId,
                fromName = "Scribe Elena",
                text = "Dyslexia mode should override monospace body text.",
                timestampMs = 1_700_000_000_000L,
                outgoing = false,
            ),
        )

        var capturedMonoFont: FontFamily? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.PIP_BOY,
                dyslexiaReadingModeEnabled = true,
            ) {
                capturedMonoFont = LocalLinkpointLook.current.monoFontFamily
                ConferenceConversationView(
                    host = host,
                    conference = conference,
                    entries = entries,
                    mutedIds = emptySet(),
                    knownNames = mapOf(senderId to "Scribe Elena"),
                    onBack = {},
                    onLeave = {},
                )
            }
        }
        composeRule.waitForIdle()

        val rowNode = composeRule.onNodeWithTag("conference_message_row_601", useUnmergedTree = true).fetchSemanticsNode()
        val bodyLayout = findTextLayoutContaining(rowNode, "Dyslexia mode should override")
        assertNotNull("Expected TextLayoutResult for conference body", bodyLayout)
        assertNotEquals(
            "Dyslexia reading mode should omit look.monoFontFamily on Pip-Boy conference body text",
            capturedMonoFont,
            bodyLayout!!.layoutInput.style.fontFamily,
        )

        // Pip-Boy terminal container chrome (timestamp placed before sender) stays intact.
        val timestampNode = findNodeWithSemanticTextContaining(rowNode, ":")
        val senderNode = findNodeWithSemanticTextContaining(rowNode, "Scribe Elena")
        assertNotNull("Expected Pip-Boy timestamp to remain intact under dyslexia mode", timestampNode)
        assertNotNull("Expected sender node to remain intact under dyslexia mode", senderNode)
        assertTrue(
            "Expected Pip-Boy timestamp to remain positioned before sender under dyslexia mode",
            timestampNode!!.boundsInRoot.left < senderNode!!.boundsInRoot.left,
        )
    }

    @Test
    fun conferenceConversationViewPipBoySupportsActiveSearchAndRlvaNameRedaction() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val lockObjectId = UUID.randomUUID()
        val senderId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val conference = ConferenceSession(
            sessionId = sessionId,
            title = "Relay Channel",
            participantIds = setOf(senderId),
            participantNames = mapOf(senderId to "Secret Agent"),
        )
        val entries = listOf(
            ConferenceChatEntry(
                id = 701L,
                sessionId = sessionId,
                fromId = senderId,
                fromName = "Secret Agent",
                text = "Beacon telemetry synchronized.",
                timestampMs = 1_700_000_000_000L,
                outgoing = false,
            ),
        )

        host.setRlvaEnabled(true)
        host.session.rlva.enabled = true
        val _ = host.session.rlva.processCommand(lockObjectId, "RelayLock", "@shownames=n")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.PIP_BOY,
            ) {
                ConferenceConversationView(
                    host = host,
                    conference = conference,
                    entries = entries,
                    mutedIds = emptySet(),
                    knownNames = mapOf(senderId to "Secret Agent"),
                    onBack = {},
                    onLeave = {},
                )
            }
        }
        composeRule.waitForIdle()

        // RLVa @shownames=n redacts sender name inside Pip-Boy conference row.
        assertEquals(0, composeRule.onAllNodesWithText("Secret Agent", substring = true).fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithText("Beacon telemetry synchronized.", substring = true).assertIsDisplayed()

        // Active search opens cleanly and highlights the matching conference message.
        val _ = composeRule.onNodeWithTag("conference_search_button").performClick()
        composeRule.onNodeWithTag("conference_search_input").performTextInput("telemetry")
        composeRule.waitForIdle()

        val rowNode = composeRule.onNodeWithTag("conference_message_row_701", useUnmergedTree = true).fetchSemanticsNode()
        val bodyLayout = findTextLayoutContaining(rowNode, "telemetry")
        assertNotNull("Expected matching search text inside Pip-Boy conference row", bodyLayout)
        assertTrue(
            "Expected search highlight span styles on matched body text",
            bodyLayout!!.layoutInput.text.spanStyles.isNotEmpty(),
        )
    }

    @Test
    fun conferenceConversationViewPipBoyMaintainsTimestampAndSenderContrastAcrossModes() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val sessionId = UUID.randomUUID()
        val senderId = UUID.randomUUID()
        val conference = ConferenceSession(
            sessionId = sessionId,
            title = "Contrast Audit",
            participantIds = setOf(senderId),
            participantNames = mapOf(senderId to "Scout Mira"),
        )
        val entries = listOf(
            ConferenceChatEntry(
                id = 801L,
                sessionId = sessionId,
                fromId = senderId,
                fromName = "Scout Mira",
                text = "Checking contrast in dark, manual light, and high-contrast modes.",
                timestampMs = 1_700_000_000_000L,
                outgoing = false,
            ),
        )

        val darkPalette = Palettes.ALL.first { !it.light }
        val lightPalette = Palettes.ALL.first { it.light }
        var activePalette by mutableStateOf(darkPalette)
        var highContrast by mutableStateOf(false)
        var capturedRowBg: Color = Color.Black
        var capturedTimestampLiveColor: Color = Color.White

        composeRule.setContent {
            LinkpointTheme(
                palette = activePalette,
                layout = LayoutPacks.PIP_BOY,
                highContrastOverride = highContrast,
            ) {
                val cs = MaterialTheme.colorScheme
                val lp = LocalLinkpoint.current
                val look = LocalLinkpointLook.current
                val tokens = resolvePipBoyRuntimeContrastTokens(
                    colorScheme = cs,
                    isLight = lp.isLight,
                    trackOutline = lp.trackOutline,
                    highContrast = look.highContrast,
                )
                capturedRowBg = ColorContrast.compositeOver(tokens.incomingLiveRowFill, cs.background)
                capturedTimestampLiveColor = tokens.timestampLiveColor
                ConferenceConversationView(
                    host = host,
                    conference = conference,
                    entries = entries,
                    mutedIds = emptySet(),
                    knownNames = mapOf(senderId to "Scout Mira"),
                    onBack = {},
                    onLeave = {},
                )
            }
        }

        val modes = listOf(
            Triple("dark-standard", darkPalette, false),
            Triple("dark-high-contrast", darkPalette, true),
            Triple("manual-light-standard", lightPalette, false),
            Triple("manual-light-high-contrast", lightPalette, true),
        )
        for ((label, palette, hc) in modes) {
            composeRule.runOnIdle {
                activePalette = palette
                highContrast = hc
            }
            composeRule.waitForIdle()

            val rowNode = composeRule.onNodeWithTag("conference_message_row_801", useUnmergedTree = true)
                .fetchSemanticsNode()
            val timestampNode = findNodeWithSemanticTextContaining(rowNode, ":")
            val senderLayout = findTextLayoutContaining(rowNode, "Scout Mira")
            val bodyLayout = findTextLayoutContaining(rowNode, "Checking contrast")
            assertNotNull("Expected timestamp node in $label", timestampNode)
            assertNotNull("Expected sender layout in $label", senderLayout)
            assertNotNull("Expected body layout in $label", bodyLayout)

            val minRatio = ColorContrast.textFloor(hc)
            val timestampRatio = ColorContrast.contrastRatio(capturedTimestampLiveColor, capturedRowBg)
            val senderRatio = ColorContrast.contrastRatio(
                senderLayout!!.layoutInput.style.color,
                capturedRowBg,
            )
            val bodyRatio = ColorContrast.contrastRatio(
                bodyLayout!!.layoutInput.style.color,
                capturedRowBg,
            )
            assertTrue(
                "Expected timestamp contrast >= $minRatio in $label, got $timestampRatio",
                timestampRatio >= minRatio,
            )
            assertTrue(
                "Expected sender contrast >= $minRatio in $label, got $senderRatio",
                senderRatio >= minRatio,
            )
            assertTrue(
                "Expected body contrast >= $minRatio in $label, got $bodyRatio",
                bodyRatio >= minRatio,
            )
        }
    }

    @Test
    fun conferenceConversationViewPreservesDefaultLayoutWithoutPipBoyChrome() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setKeywordAlertsEnabled(true)
        host.setKeywordAlertsList("auction")
        host.setKeywordAlertsWatchPrivateIm(true)

        val sessionId = UUID.randomUUID()
        val senderId = UUID.randomUUID()
        host.createContactSet(
            name = "VIP",
            colorArgb = 0xFF336699L,
            notifyPresence = false,
            sortByOnline = false,
        )
        val setId = host.contactSetState.value.sets.first { it.name == "VIP" }.id
        host.setContactSetMembers(setId, setOf(senderId))

        val conference = ConferenceSession(
            sessionId = sessionId,
            title = "Default Lounge",
            participantIds = setOf(senderId),
            participantNames = mapOf(senderId to "Aria Vance"),
        )
        val entries = listOf(
            ConferenceChatEntry(
                id = 901L,
                sessionId = sessionId,
                fromId = senderId,
                fromName = "Aria Vance",
                text = "The auction opens shortly.",
                timestampMs = 1_700_000_000_000L,
                outgoing = false,
            ),
        )

        var capturedMonoFont: FontFamily? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.DEFAULT,
            ) {
                capturedMonoFont = LocalLinkpointLook.current.monoFontFamily
                ConferenceConversationView(
                    host = host,
                    conference = conference,
                    entries = entries,
                    mutedIds = emptySet(),
                    knownNames = mapOf(senderId to "Aria Vance"),
                    onBack = {},
                    onLeave = {},
                )
            }
        }
        composeRule.waitForIdle()

        val rowNode = composeRule.onNodeWithTag("conference_message_row_901", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val _ = composeRule.onNodeWithTag("conference_set_badge_901", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("conference_keyword_alert_badge_901", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(
            app.getString(FeatureSocialR.string.chat_keyword_alert_state_a11y),
            rowNode.config[SemanticsProperties.StateDescription],
        )

        // Default layout renders non-bracketed timestamps and non-monospace body text.
        assertNull(
            "Default layout should not wrap conference timestamps in Pip-Boy brackets",
            findTextLayoutContaining(rowNode, "["),
        )
        val bodyLayout = findTextLayoutContaining(rowNode, "auction opens")
        assertNotNull("Expected TextLayoutResult for default conference body", bodyLayout)
        assertNotEquals(
            "Default layout should not force monospace font on conference message body",
            capturedMonoFont,
            bodyLayout!!.layoutInput.style.fontFamily,
        )
    }

    @Test
    fun pipBoyTerminalLogRowOptionalActionsToggleButtonRoleAndCustomActions() {
        var openCount = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.PIP_BOY,
            ) {
                androidx.compose.foundation.layout.Column {
                    PipBoyTerminalLogRow(
                        formattedTime = "12:00",
                        highlightedSender = AnnotatedString("Static Sender"),
                        senderColor = Color.Green,
                        isOutgoing = false,
                        isHistorical = false,
                        isKeywordMatch = false,
                        isActiveSearchMessage = false,
                        containerColor = Color.Black,
                        borderColor = Color.Green,
                        keywordAlertStateA11y = "Alert",
                        rowTestTag = "optional_actions_inactive_row",
                    ) {
                        Text("Read-only terminal entry.")
                    }
                    PipBoyTerminalLogRow(
                        formattedTime = "12:01",
                        highlightedSender = AnnotatedString("Action Sender"),
                        senderColor = Color.Green,
                        isOutgoing = false,
                        isHistorical = false,
                        isKeywordMatch = false,
                        isActiveSearchMessage = false,
                        containerColor = Color.Black,
                        borderColor = Color.Green,
                        keywordAlertStateA11y = "Alert",
                        rowTestTag = "optional_actions_active_row",
                        messageActionLabel = "Message actions",
                        actionsRowTestTag = "optional_actions_active_header",
                        onOpenActions = { openCount++ },
                    ) {
                        Text("Interactive terminal entry.")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val inactiveNode = composeRule.onNodeWithTag("optional_actions_inactive_row", useUnmergedTree = true)
            .fetchSemanticsNode()
        assertNull(inactiveNode.config.getOrNull(SemanticsActions.CustomActions))
        assertFalse(
            collectSubtreeNodes(inactiveNode).any { it.config.getOrNull(SemanticsProperties.Role) == Role.Button },
        )

        val activeNode = composeRule.onNodeWithTag("optional_actions_active_row", useUnmergedTree = true)
            .fetchSemanticsNode()
        assertNotNull(activeNode.config.getOrNull(SemanticsActions.CustomActions))
        val activeHeader = composeRule.onNodeWithTag("optional_actions_active_header", useUnmergedTree = true)
        assertEquals(Role.Button, activeHeader.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
        val _ = activeHeader.performClick()
        composeRule.waitForIdle()
        assertEquals(1, openCount)
    }
}
