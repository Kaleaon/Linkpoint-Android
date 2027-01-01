package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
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
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.KeywordAlertStyleResolver
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.resolveViewportDualToneStrokeColors
import app.linkpoint.viewer.ui.components.PipBoyTerminalLogRow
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
import kotlin.math.abs

/**
 * Behavioral Robolectric and look-contract tests verifying that [LayoutPacks.TERMINAL] shares
 * command-prompt chat chrome (`>` prompts, 1dp wireframe terminal log rows, monospace inputs, and
 * `> ` active HUD chip labels) via `ResolvedLook.isCommandPromptChrome`, while keeping non-terminal
 * layout packs unchanged.
 */
@RunWith(RobolectricTestRunner::class)
class TerminalChatAndChipChromeComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

        val expectedTokens = resolvePipBoyRuntimeContrastTokens(
            colorScheme = terminalCs,
            highContrast = terminalLook.highContrast,
        )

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
        assertEquals(1.dp, keywordBorder.width)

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
        assertEquals(
            defaultCs.outlineVariant,
            (defaultIncomingBorder.brush as SolidColor).value,
        )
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

        val barNode = composeRule.onNodeWithTag("chat_composer_bar")
        val _ = barNode.assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_composer_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_composer_pipboy_prompt", useUnmergedTree = true).assertExists()

        // Single 1dp top divider aligned to the top of chat_composer_bar without a duplicate outer box border.
        val _ = composeRule.onAllNodesWithTag("chat_composer_top_divider").assertCountEquals(1)
        val barBounds = barNode.getUnclippedBoundsInRoot()
        val dividerBounds = composeRule.onNodeWithTag("chat_composer_top_divider").getUnclippedBoundsInRoot()
        assertTrue(
            "chat_composer_top_divider height ${dividerBounds.height} must be ~1.dp",
            dividerBounds.height >= 0.5.dp && dividerBounds.height <= 1.5.dp,
        )
        assertTrue(
            "chat_composer_top_divider top (${dividerBounds.top}) must align with chat_composer_bar top (${barBounds.top})",
            abs(dividerBounds.top.value - barBounds.top.value) <= 1f,
        )
        val barSemanticsNode = barNode.fetchSemanticsNode()
        val barAndContainerModifiers = buildList {
            addAll(barSemanticsNode.layoutInfo.getModifierInfo())
            barSemanticsNode.parent?.layoutInfo?.getModifierInfo()?.let(::addAll)
        }
        val hasOuterBoxBorder = barAndContainerModifiers.any { info ->
            info.modifier.javaClass.name.contains("BorderModifier")
        }
        assertFalse(
            "chat_composer_bar must not draw a duplicate outer box border around its top divider in Terminal",
            hasOuterBoxBorder,
        )
    }

    @Test
    fun chatScreenComposerUsesSingleTwoDpTopDividerInTerminalHighContrastAndOuterBorderInPipBoy() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        var activePack by mutableStateOf(LayoutPacks.TERMINAL)
        var highContrast by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
                highContrastOverride = highContrast,
            ) {
                Box(Modifier.width(411.dp).fillMaxSize()) {
                    ChatScreen(host)
                }
            }
        }

        // Terminal High Contrast: single 2dp top divider aligned to chat_composer_bar with no outer BorderModifier.
        val terminalBarNode = composeRule.onNodeWithTag("chat_composer_bar")
        val _ = terminalBarNode.assertIsDisplayed()
        val _ = composeRule.onAllNodesWithTag("chat_composer_top_divider").assertCountEquals(1)
        val terminalBarBounds = terminalBarNode.getUnclippedBoundsInRoot()
        val terminalDividerBounds = composeRule.onNodeWithTag("chat_composer_top_divider").getUnclippedBoundsInRoot()
        assertTrue(
            "Terminal High Contrast chat_composer_top_divider height ${terminalDividerBounds.height} must be ~2.dp",
            terminalDividerBounds.height >= 1.5.dp && terminalDividerBounds.height <= 2.5.dp,
        )
        assertTrue(
            "Terminal High Contrast chat_composer_top_divider top (${terminalDividerBounds.top}) must align with chat_composer_bar top (${terminalBarBounds.top})",
            abs(terminalDividerBounds.top.value - terminalBarBounds.top.value) <= 1f,
        )
        val terminalSemanticsNode = terminalBarNode.fetchSemanticsNode()
        val terminalModifiers = buildList {
            addAll(terminalSemanticsNode.layoutInfo.getModifierInfo())
            terminalSemanticsNode.parent?.layoutInfo?.getModifierInfo()?.let(::addAll)
        }
        assertFalse(
            "chat_composer_bar must not draw an outer BorderModifier in Terminal High Contrast",
            terminalModifiers.any { it.modifier.javaClass.name.contains("BorderModifier") },
        )

        // Pip-Boy: retains its outer four-sided BorderModifier and omits the redundant inner top divider.
        composeRule.runOnIdle {
            activePack = LayoutPacks.PIP_BOY
            highContrast = false
        }
        composeRule.waitForIdle()

        val pipBoyBarNode = composeRule.onNodeWithTag("chat_composer_bar")
        val _ = pipBoyBarNode.assertIsDisplayed()
        composeRule.onNodeWithTag("chat_composer_top_divider").assertDoesNotExist()
        val pipBoySemanticsNode = pipBoyBarNode.fetchSemanticsNode()
        val pipBoyModifiers = buildList {
            addAll(pipBoySemanticsNode.layoutInfo.getModifierInfo())
            pipBoySemanticsNode.parent?.layoutInfo?.getModifierInfo()?.let(::addAll)
        }
        assertTrue(
            "chat_composer_bar must retain its outer BorderModifier in Pip-Boy",
            pipBoyModifiers.any { it.modifier.javaClass.name.contains("BorderModifier") },
        )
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

    private fun extractSubtreeBorderWidthsDp(rootLayoutInfo: LayoutInfo): List<Dp> {
        val widths = mutableListOf<Dp>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(rootLayoutInfo)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            for (info in current.getModifierInfo()) {
                val modifier = info.modifier
                if (!modifier.javaClass.name.contains("BorderModifier")) continue
                val widthField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
                    .mapNotNull { cls -> runCatching { cls.getDeclaredField("width") }.getOrNull() }
                    .firstOrNull()
                val widthDp = widthField?.let { field ->
                    field.isAccessible = true
                    when (val value = field.get(modifier)) {
                        is Dp -> value
                        is Float -> value.dp
                        else -> null
                    }
                }
                if (widthDp != null) {
                    widths.add(widthDp)
                }
            }
            val childrenMethod = runCatching { current.javaClass.getMethod("getChildren\$ui_release") }.getOrNull()
                ?: runCatching { current.javaClass.getMethod("getChildren") }.getOrNull()
            val children = childrenMethod?.let { runCatching { it.invoke(current) as? List<*> }.getOrNull() }.orEmpty()
            for (child in children) {
                if (child is LayoutInfo) {
                    queue.add(child)
                }
            }
        }
        return widths
    }

    @Test
    fun transcriptListAndPipBoyTerminalLogRowEnforceUnifiedBorderWidthsAcrossTerminalAndPipBoy() {
        val messages = listOf(
            TranscriptMessage(
                id = 301L,
                senderId = null,
                senderHeader = "SysOp",
                actionSenderName = "SysOp",
                bodyText = "Telemetry uplink nominal in sector alpha.",
                outgoing = false,
                timestampMs = 1_700_000_000_000L,
                isObject = false,
                isHistorical = false,
            ),
            TranscriptMessage(
                id = 302L,
                senderId = null,
                senderHeader = "Watch",
                actionSenderName = "Watch",
                bodyText = "Beacon uplink alert only.",
                outgoing = false,
                timestampMs = 1_700_000_030_000L,
                isObject = false,
                isHistorical = false,
            ),
            TranscriptMessage(
                id = 303L,
                senderId = null,
                senderHeader = "You",
                actionSenderName = "You",
                bodyText = "Holding steady.",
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

        var activePack by mutableStateOf(LayoutPacks.TERMINAL)
        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
                highContrastOverride = highContrast,
            ) {
                Column(Modifier.width(411.dp).fillMaxSize()) {
                    TranscriptList(
                        messages = messages,
                        emptyMessage = "No messages",
                        clipboardLabel = "Chat",
                        rowTestTagPrefix = "border_test_row_",
                        keywordMatcher = matcher,
                        keywordScope = KeywordAlertScope.LOCAL_CHAT,
                        searchQuery = "sector",
                        activeSearchMatch = TranscriptSearchMatch(
                            messageIndex = 0,
                            messageId = 301L,
                            field = TranscriptSearchField.BODY,
                            occurrenceIndex = 0,
                            start = 28,
                            end = 34,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    PipBoyTerminalLogRow(
                        formattedTime = "12:00",
                        highlightedSender = AnnotatedString("Fallback"),
                        senderColor = Color.Green,
                        isOutgoing = false,
                        isHistorical = false,
                        isKeywordMatch = true,
                        isActiveSearchMessage = true,
                        containerColor = Color.Black,
                        borderColor = Color.Yellow,
                        keywordAlertStateA11y = "Keyword alert",
                        messageActionLabel = "Actions",
                        rowTestTag = "fallback_terminal_log_row",
                        actionsRowTestTag = "fallback_terminal_log_row_actions",
                        onOpenActions = {},
                    ) {
                        Text("Fallback row")
                    }
                }
            }
        }

        // 1. Standard TERMINAL: all rows (active search + keyword, keyword-only, outgoing, fallback) stay 1dp.
        for (tag in listOf("border_test_row_301", "border_test_row_302", "border_test_row_303", "fallback_terminal_log_row")) {
            val widths = extractSubtreeBorderWidthsDp(
                composeRule.onNodeWithTag(tag).fetchSemanticsNode().layoutInfo,
            )
            assertTrue("Expected border on $tag under standard TERMINAL", widths.isNotEmpty())
            assertEquals("Standard TERMINAL $tag border width", 1.dp, widths.first())
        }

        // 2. High-contrast TERMINAL: all rows expand to 2dp.
        highContrast = true
        composeRule.waitForIdle()
        for (tag in listOf("border_test_row_301", "border_test_row_302", "border_test_row_303", "fallback_terminal_log_row")) {
            val widths = extractSubtreeBorderWidthsDp(
                composeRule.onNodeWithTag(tag).fetchSemanticsNode().layoutInfo,
            )
            assertTrue("Expected border on $tag under high-contrast TERMINAL", widths.isNotEmpty())
            assertEquals("High-contrast TERMINAL $tag border width", 2.dp, widths.first())
        }

        // 3. Standard PIP_BOY: emphasized rows stay 2dp, normal rows stay 1.5dp.
        highContrast = false
        activePack = LayoutPacks.PIP_BOY
        composeRule.waitForIdle()
        for (tag in listOf("border_test_row_301", "border_test_row_302", "fallback_terminal_log_row")) {
            val widths = extractSubtreeBorderWidthsDp(
                composeRule.onNodeWithTag(tag).fetchSemanticsNode().layoutInfo,
            )
            assertTrue("Expected border on $tag under standard PIP_BOY", widths.isNotEmpty())
            assertEquals("Standard PIP_BOY emphasized $tag border width", 2.dp, widths.first())
        }
        val pipBoyNormalWidths = extractSubtreeBorderWidthsDp(
            composeRule.onNodeWithTag("border_test_row_303").fetchSemanticsNode().layoutInfo,
        )
        assertTrue("Expected border on standard PIP_BOY normal row", pipBoyNormalWidths.isNotEmpty())
        assertEquals("Standard PIP_BOY normal row border width", 1.5.dp, pipBoyNormalWidths.first())

        // 4. High-contrast PIP_BOY: all rows use 2dp borders.
        highContrast = true
        composeRule.waitForIdle()
        for (tag in listOf("border_test_row_301", "border_test_row_302", "border_test_row_303", "fallback_terminal_log_row")) {
            val widths = extractSubtreeBorderWidthsDp(
                composeRule.onNodeWithTag(tag).fetchSemanticsNode().layoutInfo,
            )
            assertTrue("Expected border on $tag under high-contrast PIP_BOY", widths.isNotEmpty())
            assertEquals("High-contrast PIP_BOY $tag border width", 2.dp, widths.first())
        }
    }

    @Test
    fun highContrastTerminalAndPipBoyChatRowBordersMeetFourPointFiveContrastFloor() {
        val palette = Palettes.ALL.first()
        for (pack in listOf(LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)) {
            val cs = buildLinkpointColorScheme(palette, pack, highContrast = true)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra, highContrast = true)
            assertTrue("${pack.key} highContrast flag should be true", look.highContrast)
            assertEquals("${pack.key} high-contrast emphasisBorderWidth", 2.dp, look.emphasisBorderWidth())

            val alertStyle = KeywordAlertStyleResolver.resolveFromAccent(
                rawAccent = extra.warn,
                baseSurface = cs.surfaceContainer,
                onSurface = cs.onSurface,
            )
            val bg = cs.background.copy(alpha = 1f)

            val states = listOf(
                Triple(false, false, "normal_incoming"),
                Triple(true, false, "keyword_only"),
                Triple(false, true, "active_search_only"),
                Triple(true, true, "active_search_and_keyword"),
            )
            for ((isKeyword, isActiveSearch, label) in states) {
                val visuals = resolveChatTranscriptRowVisuals(
                    look = look,
                    colorScheme = cs,
                    resolvedAlertStyle = alertStyle,
                    isKeywordMatch = isKeyword,
                    isHistorical = false,
                    isOutgoing = false,
                    isActiveSearchMessage = isActiveSearch,
                )
                val border = requireNotNull(visuals.surfaceStyle.border)
                assertEquals("${pack.key} $label high-contrast border width", 2.dp, border.width)
                val borderColor = (border.brush as SolidColor).value
                val rowBg = ColorContrast.compositeOver(visuals.surfaceStyle.containerColor, bg)
                val bgRatio = ColorContrast.compositedContrastRatio(borderColor, bg)
                val rowRatio = ColorContrast.compositedContrastRatio(borderColor, rowBg)
                assertTrue(
                    "${pack.key} $label border contrast against background ($bgRatio) < 4.5",
                    bgRatio >= LookResolver.HIGH_CONTRAST_CHROME_FLOOR,
                )
                assertTrue(
                    "${pack.key} $label border contrast against row fill ($rowRatio) < 4.5",
                    rowRatio >= LookResolver.HIGH_CONTRAST_CHROME_FLOOR,
                )
            }

            // When both isKeywordMatch and isActiveSearchMessage are true, active search color takes precedence.
            val searchOnly = resolveChatTranscriptRowVisuals(
                look = look,
                colorScheme = cs,
                resolvedAlertStyle = alertStyle,
                isKeywordMatch = false,
                isHistorical = false,
                isOutgoing = false,
                isActiveSearchMessage = true,
            )
            val searchAndKeyword = resolveChatTranscriptRowVisuals(
                look = look,
                colorScheme = cs,
                resolvedAlertStyle = alertStyle,
                isKeywordMatch = true,
                isHistorical = false,
                isOutgoing = false,
                isActiveSearchMessage = true,
            )
            val searchAndKeywordColor = (requireNotNull(searchAndKeyword.surfaceStyle.border).brush as SolidColor).value
            val expectedActiveSearchColor = look.resolveInteractiveBorderColor(
                color = cs.secondary,
                containerColor = searchAndKeyword.surfaceStyle.containerColor,
                extraBackgrounds = listOf(cs.background),
            )
            assertEquals(
                "${pack.key} active search border must take precedence over keyword alert border",
                expectedActiveSearchColor,
                searchAndKeywordColor,
            )
            assertEquals(2.dp, requireNotNull(searchOnly.surfaceStyle.border).width)
        }
    }

    @Test
    fun terminalWorldCenterReticleRendersInStandardAndHighContrastModesWithDualToneContrast() {
        var highContrast by mutableStateOf(false)
        var observedLook: ResolvedLook? = null
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.TERMINAL,
                highContrastOverride = highContrast,
            ) {
                observedLook = LocalLinkpointLook.current
                Box(modifier = Modifier.size(160.dp)) {
                    WorldCenterReticleVisual()
                }
            }
        }

        val normalLook = requireNotNull(observedLook)
        assertEquals(NavChrome.BOTTOM_TERMINAL, normalLook.navChrome)
        assertEquals(1.dp, normalLook.controlBorderWidth)

        val normalBounds = composeRule.onNodeWithTag("world_mouselook_reticle")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(20.dp.value, normalBounds.width.value, 1f)
        assertEquals(20.dp.value, normalBounds.height.value, 1f)

        composeRule.runOnUiThread { highContrast = true }
        composeRule.waitForIdle()

        val hcLook = requireNotNull(observedLook)
        assertEquals(NavChrome.BOTTOM_TERMINAL, hcLook.navChrome)
        assertEquals(2.dp, hcLook.controlBorderWidth)

        val hcBounds = composeRule.onNodeWithTag("world_mouselook_reticle")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(20.dp.value, hcBounds.width.value, 1f)
        assertEquals(20.dp.value, hcBounds.height.value, 1f)

        for (palette in Palettes.ALL) {
            for (hc in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL, highContrast = hc)
                val lp = buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL, cs, highContrast = hc)
                val dual = resolveViewportDualToneStrokeColors(
                    strokeColor = cs.primary,
                    preferredHalo = lp.reticleHalo,
                    alternateHalo = cs.onSurface,
                    highContrast = hc,
                )
                val minRatio = ColorContrast.chromeFloor(hc)
                for (backdrop in listOf(ColorContrast.BLACK, ColorContrast.WHITE)) {
                    val haloOverBg = ColorContrast.compositeOver(dual.halo, backdrop)
                    val strokeOverHalo = ColorContrast.compositeOver(dual.stroke, haloOverBg)
                    assertTrue(
                        "${palette.key}(hc=$hc) terminal reticle stroke vs halo contrast < $minRatio",
                        ColorContrast.contrastRatio(strokeOverHalo, haloOverBg) >= minRatio,
                    )
                    val bestOverBackdrop = maxOf(
                        ColorContrast.contrastRatio(strokeOverHalo, backdrop),
                        ColorContrast.contrastRatio(haloOverBg, backdrop),
                    )
                    assertTrue(
                        "${palette.key}(hc=$hc) terminal reticle contrast over backdrop < $minRatio",
                        bestOverBackdrop >= minRatio,
                    )
                }
            }
        }
    }
}
