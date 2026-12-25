package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.core.tools.ResolvedContactSetInfo
import app.linkpoint.viewer.KeywordAlertConfig
import app.linkpoint.viewer.KeywordAlertMatcher
import app.linkpoint.viewer.KeywordAlertScope
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.KeywordAlertStyleResolver
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.TranscriptSearchField
import app.linkpoint.viewer.ui.components.TranscriptSearchMatch
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Behavioral Robolectric and look-contract tests verifying that [LayoutPacks.TERMINAL] shares
 * command-prompt chat chrome (`>` prompts, 1dp wireframe terminal log rows, monospace inputs, and
 * `> ` active HUD chip labels) via `ResolvedLook.isCommandPromptChrome`, while keeping non-terminal
 * layout packs unchanged.
 */
@RunWith(RobolectricTestRunner::class)
class TerminalChatAndChipChromeComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun setSessionFlow(session: Any, fieldName: String, value: Any?) {
        val field = session.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<Any?>
        flow.value = value
    }

    @Test
    fun resolvedLookExposesCommandPromptChromeOnlyForTerminalAndPipBoy() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            val expected = pack.navChrome == NavChrome.BOTTOM_TERMINAL || pack.navChrome == NavChrome.PIP_BOY
            assertEquals(
                "${pack.key} (${pack.navChrome}) isCommandPromptChrome mismatch",
                expected,
                look.isCommandPromptChrome,
            )
        }
        val terminalLook = LookResolver.resolve(
            LayoutPacks.TERMINAL,
            buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL),
            buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL),
        )
        assertTrue(terminalLook.isCommandPromptChrome)
        assertEquals(1.dp, terminalLook.controlBorderWidth)

        val pipBoyLook = LookResolver.resolve(
            LayoutPacks.PIP_BOY,
            buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY),
            buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY),
        )
        assertTrue(pipBoyLook.isCommandPromptChrome)
        assertEquals(1.5.dp, pipBoyLook.controlBorderWidth)

        val defaultLook = LookResolver.resolve(
            LayoutPacks.DEFAULT,
            buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT),
            buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT),
        )
        assertFalse(defaultLook.isCommandPromptChrome)
    }

    @Test
    fun transcriptRowVisualsUseOneDpWireframeBordersUnderTerminalAndPreserveDefault() {
        val palette = Palettes.ALL.first()
        val terminalCs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL)
        val terminalExtra = buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL)
        val terminalLook = LookResolver.resolve(LayoutPacks.TERMINAL, terminalCs, terminalExtra)
        val terminalAlertStyle = KeywordAlertStyleResolver.resolveFromAccent(
            rawAccent = terminalExtra.warn,
            baseSurface = terminalCs.surfaceContainer,
            onSurface = terminalCs.onSurface,
        )

        val expectedTokens = resolvePipBoyRuntimeContrastTokens(colorScheme = terminalCs)

        val incoming = resolveChatTranscriptRowVisuals(
            look = terminalLook,
            colorScheme = terminalCs,
            resolvedAlertStyle = terminalAlertStyle,
            isKeywordMatch = false,
            isHistorical = false,
            isOutgoing = false,
            isActiveSearchMessage = false,
        )
        assertEquals(expectedTokens.incomingLiveRowFill, incoming.surfaceStyle.containerColor)
        val incomingBorder = requireNotNull(incoming.surfaceStyle.border)
        assertEquals(1.dp, incomingBorder.width)
        assertEquals(
            expectedTokens.incomingRowBorder,
            (incomingBorder.brush as SolidColor).value,
        )

        val outgoing = resolveChatTranscriptRowVisuals(
            look = terminalLook,
            colorScheme = terminalCs,
            resolvedAlertStyle = terminalAlertStyle,
            isKeywordMatch = false,
            isHistorical = false,
            isOutgoing = true,
            isActiveSearchMessage = false,
        )
        assertEquals(
            expectedTokens.outgoingLiveRowFill,
            outgoing.surfaceStyle.containerColor,
        )
        val outgoingBorder = requireNotNull(outgoing.surfaceStyle.border)
        assertEquals(1.dp, outgoingBorder.width)
        assertEquals(
            expectedTokens.outgoingLiveRowBorder,
            (outgoingBorder.brush as SolidColor).value,
        )

        val keywordMatch = resolveChatTranscriptRowVisuals(
            look = terminalLook,
            colorScheme = terminalCs,
            resolvedAlertStyle = terminalAlertStyle,
            isKeywordMatch = true,
            isHistorical = false,
            isOutgoing = false,
            isActiveSearchMessage = false,
        )
        assertEquals(terminalAlertStyle.bubbleSurface, keywordMatch.surfaceStyle.containerColor)
        val keywordBorder = requireNotNull(keywordMatch.surfaceStyle.border)
        assertEquals(2.dp, keywordBorder.width)

        val defaultCs = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT)
        val defaultExtra = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT)
        val defaultLook = LookResolver.resolve(LayoutPacks.DEFAULT, defaultCs, defaultExtra)
        val defaultAlertStyle = KeywordAlertStyleResolver.resolveFromAccent(
            rawAccent = defaultExtra.warn,
            baseSurface = defaultCs.surfaceContainer,
            onSurface = defaultCs.onSurface,
        )
        val defaultIncoming = resolveChatTranscriptRowVisuals(
            look = defaultLook,
            colorScheme = defaultCs,
            resolvedAlertStyle = defaultAlertStyle,
            isKeywordMatch = false,
            isHistorical = false,
            isOutgoing = false,
            isActiveSearchMessage = false,
        )
        assertEquals(defaultCs.surfaceContainer, defaultIncoming.surfaceStyle.containerColor)
        val defaultIncomingBorder = requireNotNull(defaultIncoming.surfaceStyle.border)
        // Default live rows use the opaque outline token since the chrome contrast fix.
        assertEquals(defaultLook.controlBorderWidth.coerceAtLeast(1.dp), defaultIncomingBorder.width)
        assertEquals(defaultCs.outlineVariant, (defaultIncomingBorder.brush as SolidColor).value)
    }

    @Test
    fun worldChatBarShowsCommandPromptUnderTerminalLayout() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.TERMINAL) {
                WorldChatBar(
                    host = app.host,
                    focusRequester = remember { FocusRequester() },
                    onOpenFullChat = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_chat_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_chat_pipboy_prompt").assertExists()
    }

    @Test
    fun chatScreenComposerShowsCommandPromptUnderTerminalLayout() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 21L,
                    kind = ChatKind.LOCAL,
                    fromId = UUID.randomUUID(),
                    fromName = "Operator",
                    text = "Link established.",
                    outgoing = false,
                    timestampMs = 1_700_000_000_000L,
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.TERMINAL) {
                Box(Modifier.width(411.dp).fillMaxSize()) {
                    ChatScreen(host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("chat_composer_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_composer_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_composer_pipboy_prompt", useUnmergedTree = true).assertExists()
    }

    @Test
    fun transcriptListRendersTerminalLogRowsWithBadgesAndSearchHighlightUnderTerminalLayout() {
        val senderId = UUID.randomUUID()
        val contactSet = ContactSet(id = "ops", name = "OPS", colorArgb = 0xFF33CCFFL)
        val messages = listOf(
            TranscriptMessage(
                id = 201L,
                senderId = senderId,
                senderHeader = "SysOp",
                actionSenderName = "SysOp",
                bodyText = "Telemetry uplink nominal in sector alpha.",
                outgoing = false,
                timestampMs = 1_700_000_000_000L,
                isObject = false,
                isHistorical = false,
            ),
            TranscriptMessage(
                id = 202L,
                senderId = null,
                senderHeader = "You",
                actionSenderName = "You",
                bodyText = "Acknowledged, holding channel.",
                outgoing = true,
                timestampMs = 1_700_000_060_000L,
                isObject = false,
                isHistorical = false,
            ),
        )
        val matcher = KeywordAlertMatcher.compile(
            config = KeywordAlertConfig(
                enabled = true,
                rawKeywords = "uplink",
                watchLocalChat = true,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.TERMINAL) {
                TranscriptList(
                    messages = messages,
                    emptyMessage = "No messages",
                    clipboardLabel = "Chat",
                    rowTestTagPrefix = "local_chat_row_",
                    resolveContactSet = { id, _ ->
                        if (id == senderId) {
                            ResolvedContactSetInfo(
                                sets = listOf(contactSet),
                                primarySet = contactSet,
                                colorArgb = contactSet.colorArgb,
                                alias = null,
                            )
                        } else {
                            ResolvedContactSetInfo()
                        }
                    },
                    keywordMatcher = matcher,
                    keywordScope = KeywordAlertScope.LOCAL_CHAT,
                    searchQuery = "sector",
                    activeSearchMatch = TranscriptSearchMatch(
                        messageIndex = 0,
                        messageId = 201L,
                        field = TranscriptSearchField.BODY,
                        occurrenceIndex = 0,
                        start = 28,
                        end = 34,
                    ),
                )
            }
        }

        val _ = composeRule.onNodeWithTag("local_chat_row_201").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("local_chat_row_actions_201").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("uplink", substring = true).assertIsDisplayed()
        val _ = composeRule.onAllNodesWithText("[", substring = true).assertCountEquals(2)
        val _ = composeRule.onAllNodesWithText("]", substring = true).assertCountEquals(2)
        val _ = composeRule.onNodeWithText("SysOp", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_set_badge_201", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("chat_keyword_alert_badge_201", useUnmergedTree = true).assertExists()

        val _ = composeRule.onNodeWithTag("local_chat_row_202").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("local_chat_row_actions_202").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Acknowledged, holding channel.", substring = true).assertIsDisplayed()
    }

    @Test
    fun themedHudChipPrependsCommandPromptOnlyToActiveChipsUnderTerminalLayout() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.TERMINAL) {
                Row {
                    ThemedHudChip(
                        label = "Local",
                        selected = true,
                        onClick = {},
                        modifier = Modifier.testTag("terminal_chip_active"),
                    )
                    ThemedHudChip(
                        label = "Groups",
                        selected = false,
                        onClick = {},
                        modifier = Modifier.testTag("terminal_chip_inactive"),
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithText("> LOCAL").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("GROUPS").assertIsDisplayed()
        composeRule.onNodeWithText("> GROUPS").assertDoesNotExist()
    }

    @Test
    fun themedHudChipOmitsCommandPromptUnderDefaultLayout() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Row {
                    ThemedHudChip(
                        label = "Local",
                        selected = true,
                        onClick = {},
                        modifier = Modifier.testTag("default_chip_active"),
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithText("Local").assertIsDisplayed()
        composeRule.onNodeWithText("> LOCAL").assertDoesNotExist()
    }
}
