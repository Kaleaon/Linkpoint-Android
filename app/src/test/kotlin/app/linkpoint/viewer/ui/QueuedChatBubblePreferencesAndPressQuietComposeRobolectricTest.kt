package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.subtleContainerTint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
class QueuedChatBubblePreferencesAndPressQuietComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val pressPack by lazy { LayoutPacks.byKey("press") }
    private val nonPressPack by lazy { LayoutPacks.ALL.first { it.look.card != CardStyle.QUIET } }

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

    private fun renderedFontSizeSp(text: String): Float {
        val node = composeRule.onNodeWithText(text).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        val _ = node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        assertTrue("Expected text layout result for '$text'", layouts.isNotEmpty())
        return layouts.first().layoutInput.style.fontSize.value
    }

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
        val _ = composeRule.onAllNodesWithText("·", substring = true).assertCountEquals(0)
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
}
