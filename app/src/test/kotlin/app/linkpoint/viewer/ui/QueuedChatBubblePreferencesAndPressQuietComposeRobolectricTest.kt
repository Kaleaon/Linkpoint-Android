package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import app.linkpoint.core.OutboundChatTarget
import app.linkpoint.core.QueuedChatMessage
import app.linkpoint.core.QueuedChatStatus
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.ChatFontSize
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDyslexiaReadingModeEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceRuleStyle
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
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QueuedChatBubblePreferencesAndPressQuietComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val pressPack by lazy { LayoutPacks.byKey("press") }
    private val artDecoPack by lazy { LayoutPacks.byKey("art_deco") }
    private val swissPack by lazy { LayoutPacks.SWISS }
    private val pipBoyPack by lazy { LayoutPacks.PIP_BOY }
    private val terminalPack by lazy { LayoutPacks.byKey("terminal") }
    private val nonPressPack by lazy {
        LayoutPacks.ALL.first {
            it.look.card != CardStyle.QUIET &&
                it.look.card != CardStyle.RULE &&
                it.navChrome != NavChrome.PIP_BOY &&
                it.navChrome != NavChrome.BOTTOM_TERMINAL
        }
    }

    private fun sampleQueuedMessage(
        clientId: String = "q1",
        text: String = "Queued outbound dispatch waiting for reconnect.",
        status: QueuedChatStatus = QueuedChatStatus.PENDING,
        enqueuedAtMs: Long = ZonedDateTime.of(2026, 1, 15, 14, 22, 47, 0, ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli(),
    ): QueuedChatMessage = QueuedChatMessage(
        clientId = clientId,
        target = OutboundChatTarget.LocalChat(),
        text = text,
        enqueuedAtMs = enqueuedAtMs,
        status = status,
    )

    private fun renderedTextLayout(text: String, useUnmergedTree: Boolean = false): TextLayoutResult {
        val node = composeRule.onNodeWithText(text, useUnmergedTree = useUnmergedTree).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        val _ = node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        assertTrue("Expected text layout result for '$text'", layouts.isNotEmpty())
        return layouts.first()
    }

    private fun renderedFontSizeSp(text: String): Float = renderedTextLayout(text).layoutInput.style.fontSize.value

    @Test
    fun queuedChatBubbleScalesTextWithLargeFontSizeInTranscriptList() {
        val queued = sampleQueuedMessage(clientId = "scale_large", text = "Large queued message body")
        var baseBodySp = 0f

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                baseBodySp = MaterialTheme.typography.bodyMedium.fontSize.value
                TranscriptList(
                    messages = emptyList(),
                    emptyMessage = "Empty",
                    clipboardLabel = "Chat",
                    rowTestTagPrefix = "test_row_",
                    queuedMessages = listOf(queued),
                    chatFontSize = ChatFontSize.LARGE,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        val _ = composeRule.onNodeWithTag("chat_queued_row_scale_large").assertIsDisplayed()
        assertEquals(baseBodySp * ChatFontSize.LARGE.scale, renderedFontSizeSp(queued.text), 0.05f)
    }

    @Test
    fun queuedChatBubbleScalesTextWithSmallFontSizeInTranscriptList() {
        val queued = sampleQueuedMessage(clientId = "scale_small", text = "Small queued message body")
        var baseBodySp = 0f

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                baseBodySp = MaterialTheme.typography.bodyMedium.fontSize.value
                TranscriptList(
                    messages = emptyList(),
                    emptyMessage = "Empty",
                    clipboardLabel = "Chat",
                    rowTestTagPrefix = "test_row_",
                    queuedMessages = listOf(queued),
                    chatFontSize = ChatFontSize.SMALL,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        val _ = composeRule.onNodeWithTag("chat_queued_row_scale_small").assertIsDisplayed()
        assertEquals(baseBodySp * ChatFontSize.SMALL.scale, renderedFontSizeSp(queued.text), 0.05f)
    }

    @Test
    fun queuedChatBubbleHidesTimestampWhenShowChatTimestampsIsFalse() {
        val queued = sampleQueuedMessage(clientId = "hide_ts", text = "No timestamp queued message")
        val hiddenTime = requireNotNull(
            formatChatTimestamp(
                timestampMs = queued.enqueuedAtMs,
                showTimestamps = true,
                showSeconds = false,
                locale = Locale.getDefault(),
            ),
        )
        val hiddenTimeWithSeconds = requireNotNull(
            formatChatTimestamp(
                timestampMs = queued.enqueuedAtMs,
                showTimestamps = true,
                showSeconds = true,
                locale = Locale.getDefault(),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                TranscriptList(
                    messages = emptyList(),
                    emptyMessage = "Empty",
                    clipboardLabel = "Chat",
                    rowTestTagPrefix = "test_row_",
                    queuedMessages = listOf(queued),
                    showChatTimestamps = false,
                    showChatTimestampSeconds = true,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        val _ = composeRule.onNodeWithText(queued.text).assertIsDisplayed()
        val _ = composeRule.onAllNodesWithText(hiddenTime, substring = true, useUnmergedTree = true).assertCountEquals(0)
        val _ = composeRule.onAllNodesWithText(hiddenTimeWithSeconds, substring = true, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun queuedChatBubbleShowsSecondsWhenShowChatTimestampSecondsIsTrue() {
        val queued = sampleQueuedMessage(clientId = "show_secs", text = "Timestamp with seconds")
        val expectedWithSeconds = requireNotNull(
            formatChatTimestamp(
                timestampMs = queued.enqueuedAtMs,
                showTimestamps = true,
                showSeconds = true,
                locale = Locale.getDefault(),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                TranscriptList(
                    messages = emptyList(),
                    emptyMessage = "Empty",
                    clipboardLabel = "Chat",
                    rowTestTagPrefix = "test_row_",
                    queuedMessages = listOf(queued),
                    showChatTimestamps = true,
                    showChatTimestampSeconds = true,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        val _ = composeRule.onNodeWithText("· $expectedWithSeconds", substring = true, useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    fun pressQuietQueuedRowStyleIsTransparentRuledWithContrastSafeAccentAcrossAllPalettesAndStates() {
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, pressPack)
            val extra = buildLinkpointExtraColors(palette, pressPack)
            val look = LookResolver.resolve(pressPack, cs, extra)
            assertEquals(CardStyle.QUIET, look.look.card)

            for (status in QueuedChatStatus.entries) {
                val isFailed = status == QueuedChatStatus.FAILED
                val rawAccent = if (isFailed) cs.error else extra.warn
                val bubbleBg = if (isFailed) {
                    cs.subtleContainerTint(ContainerTone.ERROR)
                } else {
                    cs.subtleContainerTint(ContainerTone.TERTIARY, alpha = 0.12f)
                }
                val style = resolveQueuedChatRowSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    rawAccentColor = rawAccent,
                    bubbleBg = bubbleBg,
                    bubbleBorder = rawAccent.copy(alpha = 0.50f),
                )

                assertEquals("${palette.key}/$status: containerColor", Color.Transparent, style.containerColor)
                assertNull("${palette.key}/$status: border must be null", style.border)
                assertNull("${palette.key}/$status: borderColor must be null", style.borderColor)
                assertFalse("${palette.key}/$status: useDefaultBorder must be false", style.useDefaultBorder)
                assertTrue(
                    "${palette.key}/$status: bottomRuleWidth must be >= 1.dp",
                    style.bottomRuleWidth >= 1.dp,
                )
                assertEquals("${palette.key}/$status: startAccentBarWidth", 3.dp, style.startAccentBarWidth)
                assertTrue(
                    "${palette.key}/$status: bottom rule contrast >= WCAG AA chrome (3.0:1)",
                    ColorContrast.contrastRatio(style.bottomRuleColor, cs.surface) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "${palette.key}/$status: leading accent bar contrast >= WCAG AA chrome (3.0:1)",
                    ColorContrast.contrastRatio(style.startAccentBarColor, cs.surface) >= ColorContrast.WCAG_AA_CHROME,
                )
            }
        }
    }

    @Test
    fun pressQuietQueuedChatBubbleRendersFullWidthAndRespectsCancelTouchTargetAndSendingState() {
        val pending = sampleQueuedMessage(clientId = "p1", text = "Pending message", status = QueuedChatStatus.PENDING)
        val sending = sampleQueuedMessage(clientId = "s1", text = "Sending message", status = QueuedChatStatus.SENDING)
        val failed = sampleQueuedMessage(clientId = "f1", text = "Failed message", status = QueuedChatStatus.FAILED)
        val cancelledIds = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                TranscriptList(
                    messages = emptyList(),
                    emptyMessage = "Empty",
                    clipboardLabel = "Chat",
                    rowTestTagPrefix = "test_row_",
                    queuedMessages = listOf(pending, sending, failed),
                    onCancelQueued = { cancelledIds += it },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        for (id in listOf("p1", "s1", "f1")) {
            val rowBounds = composeRule.onNodeWithTag("chat_queued_row_$id", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val surfaceBounds = composeRule.onNodeWithTag("chat_queued_surface_$id", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Press quiet queued surface ($id) width (${surfaceBounds.width}) should match row width (${rowBounds.width})",
                abs(surfaceBounds.width.value - rowBounds.width.value) <= 2f,
            )
        }

        val _ = composeRule.onNodeWithTag("chat_queued_cancel_p1")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("chat_queued_cancel_f1")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.onNodeWithTag("chat_queued_cancel_s1").assertDoesNotExist()
        assertEquals(listOf("p1", "f1"), cancelledIds)
    }

    @Test
    fun nonPressLayoutPackPreservesRightAlignedCappedTintedQueuedBubble() {
        val palette = Palettes.ALL.first()
        val cs = buildLinkpointColorScheme(palette, nonPressPack)
        val extra = buildLinkpointExtraColors(palette, nonPressPack)
        val look = LookResolver.resolve(nonPressPack, cs, extra)
        val bubbleBg = cs.subtleContainerTint(ContainerTone.TERTIARY, alpha = 0.12f)
        val bubbleBorder = extra.warn.copy(alpha = 0.50f)

        val style = resolveQueuedChatRowSurfaceStyle(
            look = look,
            colorScheme = cs,
            rawAccentColor = extra.warn,
            bubbleBg = bubbleBg,
            bubbleBorder = bubbleBorder,
        )
        assertEquals(bubbleBg, style.containerColor)
        assertNotEquals(Color.Transparent, style.containerColor)
        assertEquals(bubbleBorder, style.borderColor)
        assertTrue(style.useDefaultBorder)
        assertEquals(0.dp, style.bottomRuleWidth)
        assertEquals(0.dp, style.startAccentBarWidth)

        val queued = sampleQueuedMessage(
            clientId = "non_press",
            text = "Short queued text",
            status = QueuedChatStatus.PENDING,
        )
        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = nonPressPack) {
                TranscriptList(
                    messages = emptyList(),
                    emptyMessage = "Empty",
                    clipboardLabel = "Chat",
                    rowTestTagPrefix = "test_row_",
                    queuedMessages = listOf(queued),
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        val rowBounds = composeRule.onNodeWithTag("chat_queued_row_non_press", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val surfaceBounds = composeRule.onNodeWithTag("chat_queued_surface_non_press", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Non-Press queued bubble width (${surfaceBounds.width}) should be capped <= 320.dp",
            surfaceBounds.width <= 320.5.dp,
        )
        assertTrue(
            "Non-Press queued bubble should stay right-aligned with row right edge",
            abs(surfaceBounds.right.value - rowBounds.right.value) <= 2f,
        )
    }

    @Test
    fun pipBoyQueuedRowStyleUsesRuntimeContrastTokensAndVerifiedBorderAcrossAllPalettesHighContrastAndStates() {
        for (highContrast in listOf(false, true)) {
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            val textFloor = ColorContrast.textFloor(highContrast)
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pipBoyPack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pipBoyPack, highContrast = highContrast)
                val look = LookResolver.resolve(pipBoyPack, cs, extra, highContrast = highContrast)
                val tokens = resolvePipBoyRuntimeContrastTokens(
                    colorScheme = cs,
                    highContrast = highContrast,
                )
                assertTrue("${palette.key}: Pip-Boy look must be command-prompt chrome", look.isCommandPromptChrome)

                for (status in QueuedChatStatus.entries) {
                    val isFailed = status == QueuedChatStatus.FAILED
                    val rawAccent = if (isFailed) cs.error else extra.warn
                    val bubbleBg = if (isFailed) {
                        cs.subtleContainerTint(ContainerTone.ERROR, highContrast = highContrast)
                    } else {
                        cs.subtleContainerTint(ContainerTone.TERTIARY, alpha = 0.12f, highContrast = highContrast)
                    }
                    val style = resolveQueuedChatRowSurfaceStyle(
                        look = look,
                        colorScheme = cs,
                        rawAccentColor = rawAccent,
                        bubbleBg = bubbleBg,
                        bubbleBorder = rawAccent.copy(alpha = 0.50f),
                    )
                    val ctx = "${palette.key}/hc=$highContrast/$status"

                    assertEquals("$ctx: containerColor must use outgoingLiveRowFill", tokens.outgoingLiveRowFill, style.containerColor)
                    assertNotNull("$ctx: border must be non-null", style.border)
                    assertEquals("$ctx: bottomRuleWidth must be 0.dp", 0.dp, style.bottomRuleWidth)
                    assertEquals("$ctx: startAccentBarWidth must be 0.dp", 0.dp, style.startAccentBarWidth)

                    val borderColor = (style.border?.brush as? SolidColor)?.value
                    assertNotNull("$ctx: border brush must be SolidColor", borderColor)
                    val resolvedBorder = requireNotNull(borderColor)
                    assertTrue(
                        "$ctx: border contrast against background must be >= $chromeFloor",
                        ColorContrast.contrastRatio(resolvedBorder, cs.background) >= chromeFloor,
                    )
                    assertTrue(
                        "$ctx: border contrast against row fill must be >= $chromeFloor",
                        ColorContrast.contrastRatio(resolvedBorder, style.containerColor) >= chromeFloor,
                    )
                    assertTrue(
                        "$ctx: onSurface contrast against row fill must be >= $textFloor",
                        ColorContrast.contrastRatio(cs.onSurface, style.containerColor) >= textFloor,
                    )
                }
            }
        }
    }

    @Test
    fun pipBoyQueuedChatRowRendersFullWidthLeftAlignedWithBracketedTimestampMonospaceAndCancelTarget() {
        val pending = sampleQueuedMessage(clientId = "pb_p1", text = "Pip-Boy pending dispatch", status = QueuedChatStatus.PENDING)
        val sending = sampleQueuedMessage(clientId = "pb_s1", text = "Pip-Boy sending dispatch", status = QueuedChatStatus.SENDING)
        val failed = sampleQueuedMessage(clientId = "pb_f1", text = "Pip-Boy failed dispatch", status = QueuedChatStatus.FAILED)
        val expectedTime = requireNotNull(
            formatChatTimestamp(
                timestampMs = pending.enqueuedAtMs,
                showTimestamps = true,
                showSeconds = false,
                locale = Locale.getDefault(),
            ),
        )
        val cancelledIds = mutableListOf<String>()
        var expectedMonoFont: FontFamily? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pipBoyPack) {
                expectedMonoFont = LocalLinkpointLook.current.monoFontFamily
                TranscriptList(
                    messages = emptyList(),
                    emptyMessage = "Empty",
                    clipboardLabel = "Chat",
                    rowTestTagPrefix = "test_row_",
                    queuedMessages = listOf(pending, sending, failed),
                    onCancelQueued = { cancelledIds += it },
                    showChatTimestamps = true,
                    showChatTimestampSeconds = false,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        for (id in listOf("pb_p1", "pb_s1", "pb_f1")) {
            val rowBounds = composeRule.onNodeWithTag("chat_queued_row_$id", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val surfaceBounds = composeRule.onNodeWithTag("chat_queued_surface_$id", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Pip-Boy queued surface ($id) width (${surfaceBounds.width}) should match row width (${rowBounds.width})",
                abs(surfaceBounds.width.value - rowBounds.width.value) <= 2f,
            )
            assertTrue(
                "Pip-Boy queued surface ($id) should be left-aligned with row left edge",
                abs(surfaceBounds.left.value - rowBounds.left.value) <= 2f,
            )
        }

        val _ = composeRule.onAllNodesWithText(expectedTime, useUnmergedTree = true)
            .assertCountEquals(3)
        val _ = composeRule.onAllNodesWithText("· $expectedTime", substring = true, useUnmergedTree = true)
            .assertCountEquals(0)

        val bodyLayout = renderedTextLayout(pending.text)
        assertEquals(expectedMonoFont, bodyLayout.layoutInput.style.fontFamily)

        val _ = composeRule.onNodeWithTag("chat_queued_cancel_pb_p1")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("chat_queued_cancel_pb_f1")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.onNodeWithTag("chat_queued_cancel_pb_s1").assertDoesNotExist()
        assertEquals(listOf("pb_p1", "pb_f1"), cancelledIds)
    }

    @Test
    fun pipBoyQueuedChatRowHandlesDisabledTimestampsDyslexiaModeAndBottomTerminalChrome() {
        val queued = sampleQueuedMessage(clientId = "pb_edge", text = "Dyslexia and no timestamp queued text")
        var expectedMonoFont: FontFamily? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pipBoyPack) {
                expectedMonoFont = LocalLinkpointLook.current.monoFontFamily
                CompositionLocalProvider(LocalDyslexiaReadingModeEnabled provides true) {
                    TranscriptList(
                        messages = emptyList(),
                        emptyMessage = "Empty",
                        clipboardLabel = "Chat",
                        rowTestTagPrefix = "test_row_",
                        queuedMessages = listOf(queued),
                        onCancelQueued = null,
                        showChatTimestamps = false,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithText(queued.text).assertIsDisplayed()
        assertNotEquals(
            "Dyslexia reading mode should avoid forcing monospace font on queued body text",
            expectedMonoFont,
            renderedTextLayout(queued.text).layoutInput.style.fontFamily,
        )
        val _ = composeRule.onAllNodesWithText("[", substring = true, useUnmergedTree = true).assertCountEquals(0)
        composeRule.onNodeWithTag("chat_queued_cancel_pb_edge").assertDoesNotExist()

        val palette = Palettes.ALL.first()
        val cs = buildLinkpointColorScheme(palette, terminalPack)
        val extra = buildLinkpointExtraColors(palette, terminalPack)
        val terminalLook = LookResolver.resolve(terminalPack, cs, extra)
        assertTrue(terminalLook.isCommandPromptChrome)
        val terminalStyle = resolveQueuedChatRowSurfaceStyle(
            look = terminalLook,
            colorScheme = cs,
            rawAccentColor = extra.warn,
            bubbleBg = cs.subtleContainerTint(ContainerTone.TERTIARY, alpha = 0.12f),
            bubbleBorder = extra.warn.copy(alpha = 0.50f),
        )
        assertNotNull("Bottom terminal queued row should resolve contrast-verified border", terminalStyle.border)
    }

    @Test
    fun ruledPacksQueuedRowStyleUsesTransparentGroundAndContrastSafeTopHairlineAcrossAllPalettesHighContrastAndStates() {
        val rulePacks = listOf(artDecoPack, swissPack)
        for (pack in rulePacks) {
            for (highContrast in listOf(false, true)) {
                for (palette in Palettes.ALL) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    assertEquals("${pack.key}/${palette.key}: expected CardStyle.RULE", CardStyle.RULE, look.look.card)

                    for (status in QueuedChatStatus.entries) {
                        val isFailed = status == QueuedChatStatus.FAILED
                        val rawAccent = if (isFailed) cs.error else extra.warn
                        val bubbleBg = if (isFailed) {
                            cs.subtleContainerTint(ContainerTone.ERROR, highContrast = highContrast)
                        } else {
                            cs.subtleContainerTint(ContainerTone.TERTIARY, alpha = 0.12f, highContrast = highContrast)
                        }
                        val style = resolveQueuedChatRowSurfaceStyle(
                            look = look,
                            colorScheme = cs,
                            rawAccentColor = rawAccent,
                            bubbleBg = bubbleBg,
                            bubbleBorder = rawAccent.copy(alpha = 0.50f),
                        )
                        val ctx = "${pack.key}/${palette.key}/hc=$highContrast/$status"

                        val expectedContainer = if (highContrast) cs.surface.copy(alpha = 1f) else Color.Transparent
                        assertEquals("$ctx: containerColor", expectedContainer, style.containerColor)
                        assertEquals("$ctx: containerColor matches look.cardSurface", look.cardSurface, style.containerColor)
                        assertNull("$ctx: border must be null", style.border)
                        assertEquals("$ctx: borderColor must preserve semantic accent", rawAccent, style.borderColor)
                        assertTrue("$ctx: useDefaultBorder must be true for top hairline routing", style.useDefaultBorder)
                        assertEquals("$ctx: bottomRuleWidth", 0.dp, style.bottomRuleWidth)
                        assertEquals("$ctx: startAccentBarWidth", 0.dp, style.startAccentBarWidth)

                        val ruleStyle = resolveThemedSurfaceRuleStyle(
                            look = look,
                            role = ThemedSurfaceRole.CARD,
                            useDefaultBorder = style.useDefaultBorder,
                            border = style.border,
                            borderColor = style.borderColor,
                            containerColor = style.containerColor,
                            colorScheme = cs,
                        )
                        assertEquals("$ctx: topRuleWidth", look.cardTopRuleWidth, ruleStyle.topRuleWidth)
                        assertTrue("$ctx: topRuleWidth must be >= 1.dp", ruleStyle.topRuleWidth >= 1.dp)
                        assertEquals("$ctx: bottomRuleWidth", 0.dp, ruleStyle.bottomRuleWidth)
                        assertTrue(
                            "$ctx: top hairline contrast must be >= ${look.chromeFloor}",
                            ColorContrast.contrastRatio(ruleStyle.ruleColor, look.cardContrastSurface) >= look.chromeFloor,
                        )
                    }
                }
            }
        }
    }

    private fun assertRuledPackQueuedChatBubbleRendersFullWidthAndRespectsCancelTouchTarget(
        pack: app.linkpoint.viewer.theme.LayoutPack,
    ) {
        val pending = sampleQueuedMessage(clientId = "${pack.key}_p1", text = "Pending ruled message", status = QueuedChatStatus.PENDING)
        val sending = sampleQueuedMessage(clientId = "${pack.key}_s1", text = "Sending ruled message", status = QueuedChatStatus.SENDING)
        val failed = sampleQueuedMessage(clientId = "${pack.key}_f1", text = "Failed ruled message", status = QueuedChatStatus.FAILED)
        val cancelledIds = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                TranscriptList(
                    messages = emptyList(),
                    emptyMessage = "Empty",
                    clipboardLabel = "Chat",
                    rowTestTagPrefix = "test_row_",
                    queuedMessages = listOf(pending, sending, failed),
                    onCancelQueued = { cancelledIds += it },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        for (id in listOf("${pack.key}_p1", "${pack.key}_s1", "${pack.key}_f1")) {
            val rowBounds = composeRule.onNodeWithTag("chat_queued_row_$id", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val surfaceBounds = composeRule.onNodeWithTag("chat_queued_surface_$id", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "${pack.key} ruled queued surface ($id) width (${surfaceBounds.width}) should match row width (${rowBounds.width})",
                abs(surfaceBounds.width.value - rowBounds.width.value) <= 2f,
            )
        }

        val _ = composeRule.onNodeWithTag("chat_queued_cancel_${pack.key}_p1")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("chat_queued_cancel_${pack.key}_f1")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.onNodeWithTag("chat_queued_cancel_${pack.key}_s1").assertDoesNotExist()
        assertEquals(listOf("${pack.key}_p1", "${pack.key}_f1"), cancelledIds)
    }

    @Test
    fun artDecoRuledQueuedChatBubbleRendersFullWidthAndRespectsCancelTouchTargetAndSendingState() {
        assertRuledPackQueuedChatBubbleRendersFullWidthAndRespectsCancelTouchTarget(artDecoPack)
    }

    @Test
    fun swissRuledQueuedChatBubbleRendersFullWidthAndRespectsCancelTouchTargetAndSendingState() {
        assertRuledPackQueuedChatBubbleRendersFullWidthAndRespectsCancelTouchTarget(swissPack)
    }
}
