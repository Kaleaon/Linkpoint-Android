package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.ui.NotificationAlertSeverity
import app.linkpoint.viewer.ui.resolveNotificationCardSurfaceStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Robolectric Compose tests verifying that [ThemedTintedBadge] renders an opaque
 * 1dp bordered sharp-cornered box in [LayoutPacks.BRUTALIST] even when callers pass
 * `showBorder = false`, `useDefaultBorder = false`, and rounded shapes, while preserving
 * translucent borderless rendering in non-Brutalist packs.
 */
@RunWith(RobolectricTestRunner::class)
class ThemedTintedBadgeBrutalistComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private data class BorderInfo(
        val width: Dp,
        val color: Color?,
        val shape: Shape?,
    )

    private fun collectSubtreeLayoutInfos(rootLayoutInfo: LayoutInfo): List<LayoutInfo> {
        val result = mutableListOf<LayoutInfo>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(rootLayoutInfo)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            result.add(current)
            val childrenMethod = runCatching { current.javaClass.getMethod("getChildren\$ui_release") }.getOrNull()
                ?: runCatching { current.javaClass.getMethod("getChildren") }.getOrNull()
            val children = childrenMethod?.invoke(current) as? List<*>
            children?.filterIsInstance<LayoutInfo>()?.let(queue::addAll)
        }
        return result
    }

    private fun extractBackgroundColors(layoutInfo: LayoutInfo): List<Pair<Color, Shape?>> = collectSubtreeLayoutInfos(layoutInfo).flatMap { info ->
        info.getModifierInfo().mapNotNull { modInfo ->
            val modifier = modInfo.modifier
            if (modifier.javaClass.simpleName != "BackgroundElement") return@mapNotNull null
            val colorField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
                .mapNotNull { cls -> runCatching { cls.getDeclaredField("color") }.getOrNull() }
                .firstOrNull()
            val shapeField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
                .mapNotNull { cls -> runCatching { cls.getDeclaredField("shape") }.getOrNull() }
                .firstOrNull()
            val color = colorField?.let { field ->
                field.isAccessible = true
                when (val raw = field.get(modifier)) {
                    is Color -> raw
                    is Long -> Color(raw.toULong())
                    else -> null
                }
            } ?: return@mapNotNull null
            val shape = shapeField?.let { field ->
                field.isAccessible = true
                field.get(modifier) as? Shape
            }
            color to shape
        }
    }

    private fun extractBorders(layoutInfo: LayoutInfo): List<BorderInfo> = collectSubtreeLayoutInfos(layoutInfo).flatMap { info ->
        info.getModifierInfo().mapNotNull { modInfo ->
            val modifier = modInfo.modifier
            if (!modifier.javaClass.name.contains("BorderModifier")) return@mapNotNull null
            val widthField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
                .mapNotNull { cls -> runCatching { cls.getDeclaredField("width") }.getOrNull() }
                .firstOrNull()
            val brushField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
                .mapNotNull { cls -> runCatching { cls.getDeclaredField("brush") }.getOrNull() }
                .firstOrNull()
            val shapeField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
                .mapNotNull { cls -> runCatching { cls.getDeclaredField("shape") }.getOrNull() }
                .firstOrNull()
            val width = widthField?.let { field ->
                field.isAccessible = true
                when (val raw = field.get(modifier)) {
                    is Dp -> raw
                    is Float -> raw.dp
                    else -> null
                }
            } ?: return@mapNotNull null
            val color = brushField?.let { field ->
                field.isAccessible = true
                (field.get(modifier) as? SolidColor)?.value
            }
            val shape = shapeField?.let { field ->
                field.isAccessible = true
                field.get(modifier) as? Shape
            }
            BorderInfo(width = width, color = color, shape = shape)
        }
    }

    @Test
    fun brutalistBadgeRendersOpaque1dpBorderedSharpBoxEvenWhenShowBorderIsFalseAndRoundedShapePassed() {
        val palette = Palettes.ALL.first()
        val expectedBrutalistBg = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST, highContrast = false)
            .surfaceContainerLowest
            .copy(alpha = 1f)
        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.BRUTALIST,
                highContrastOverride = highContrast,
            ) {
                ThemedTintedBadge(
                    text = "3 LAYERS",
                    tintColor = MaterialTheme.colorScheme.primary,
                    tintAlpha = 0.16f,
                    shape = RoundedCornerShape(8.dp),
                    showBorder = false,
                    useDefaultBorder = false,
                    modifier = Modifier.testTag("brutalist_tinted_badge"),
                )
            }
        }
        composeRule.waitForIdle()

        val badgeNode = composeRule.onNodeWithTag("brutalist_tinted_badge")
        val _ = badgeNode.assertIsDisplayed()
        val _ = composeRule.onNodeWithText("3 LAYERS").assertIsDisplayed()

        val aaLayoutInfo = badgeNode.fetchSemanticsNode().layoutInfo
        val aaBackgrounds = extractBackgroundColors(aaLayoutInfo)
        assertTrue(
            "Brutalist badge must paint opaque surfaceContainerLowest background, got $aaBackgrounds",
            aaBackgrounds.any { (color, shape) ->
                color == expectedBrutalistBg && color.alpha == 1.0f && shape == RectangleShape
            },
        )
        val aaBorders = extractBorders(aaLayoutInfo)
        assertTrue(
            "Brutalist badge must render a 1.dp opaque RectangleShape border even when showBorder=false, got $aaBorders",
            aaBorders.any { border ->
                border.width == 1.dp &&
                    border.color != null &&
                    border.color.alpha == 1.0f &&
                    border.shape == RectangleShape
            },
        )

        // High-Contrast Brutalist escalates border width to 2.dp while staying opaque and sharp-cornered.
        highContrast = true
        composeRule.waitForIdle()
        val hcLayoutInfo = badgeNode.fetchSemanticsNode().layoutInfo
        val hcBorders = extractBorders(hcLayoutInfo)
        assertTrue(
            "High-Contrast Brutalist badge must render a 2.dp opaque RectangleShape border, got $hcBorders",
            hcBorders.any { border ->
                border.width == 2.dp &&
                    border.color != null &&
                    border.color.alpha == 1.0f &&
                    border.shape == RectangleShape
            },
        )
    }

    @Test
    fun nonBrutalistBadgePreservesTranslucentFillCustomShapeAndBorderlessBehavior() {
        val palette = Palettes.ALL.first()
        val customShape = RoundedCornerShape(6.dp)

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.DEFAULT,
                highContrastOverride = false,
            ) {
                ThemedTintedBadge(
                    text = "3 layers",
                    tintColor = MaterialTheme.colorScheme.primary,
                    tintAlpha = 0.16f,
                    shape = customShape,
                    showBorder = false,
                    useDefaultBorder = false,
                    modifier = Modifier.testTag("default_tinted_badge"),
                )
            }
        }
        composeRule.waitForIdle()

        val badgeNode = composeRule.onNodeWithTag("default_tinted_badge")
        val _ = badgeNode.assertIsDisplayed()
        val layoutInfo = badgeNode.fetchSemanticsNode().layoutInfo
        val backgrounds = extractBackgroundColors(layoutInfo)
        assertTrue(
            "Non-Brutalist badge must preserve translucent tint fill and caller shape, got $backgrounds",
            backgrounds.any { (color, shape) ->
                color.alpha > 0f && color.alpha < 1f && shape == customShape
            },
        )
        val borders = extractBorders(layoutInfo)
        assertEquals(
            "Non-Brutalist badge with showBorder=false and useDefaultBorder=false must omit border",
            emptyList<BorderInfo>(),
            borders,
        )
    }

    @Test
    fun terminalBadgeRendersOpaqueWireframeBorderAnd4dpBadgeShapeEvenWhenShowBorderIsFalseAndCustomShapePassed() {
        val palette = Palettes.ALL.first()
        val expectedTerminalBg = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL, highContrast = false)
            .surfaceContainerLowest
            .copy(alpha = 1f)
        val expectedBadgeShape = RoundedCornerShape(4.dp)
        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.TERMINAL,
                highContrastOverride = highContrast,
            ) {
                ThemedTintedBadge(
                    text = "3 LAYERS",
                    tintColor = MaterialTheme.colorScheme.primary,
                    tintAlpha = 0.16f,
                    shape = RoundedCornerShape(12.dp),
                    showBorder = false,
                    useDefaultBorder = false,
                    modifier = Modifier.testTag("terminal_tinted_badge"),
                )
            }
        }
        composeRule.waitForIdle()

        val badgeNode = composeRule.onNodeWithTag("terminal_tinted_badge")
        val _ = badgeNode.assertIsDisplayed()
        val _ = composeRule.onNodeWithText("3 LAYERS").assertIsDisplayed()

        val aaLayoutInfo = badgeNode.fetchSemanticsNode().layoutInfo
        val aaBackgrounds = extractBackgroundColors(aaLayoutInfo)
        assertTrue(
            "Terminal badge must paint opaque surfaceContainerLowest background with 4dp badgeShape, got $aaBackgrounds",
            aaBackgrounds.any { (color, shape) ->
                color == expectedTerminalBg && color.alpha == 1.0f && shape == expectedBadgeShape
            },
        )
        val aaBorders = extractBorders(aaLayoutInfo)
        assertTrue(
            "Terminal badge must render a 1.dp opaque 4dp-corner border even when showBorder=false, got $aaBorders",
            aaBorders.any { border ->
                border.width == 1.dp &&
                    border.color != null &&
                    border.color.alpha == 1.0f &&
                    border.shape == expectedBadgeShape
            },
        )

        highContrast = true
        composeRule.waitForIdle()
        val hcLayoutInfo = badgeNode.fetchSemanticsNode().layoutInfo
        val hcBorders = extractBorders(hcLayoutInfo)
        assertTrue(
            "High-Contrast Terminal badge must render a 2.dp opaque 4dp-corner border, got $hcBorders",
            hcBorders.any { border ->
                border.width == 2.dp &&
                    border.color != null &&
                    border.color.alpha == 1.0f &&
                    border.shape == expectedBadgeShape
            },
        )
    }

    @Test
    fun terminalStateBlockDiagnosticLogBannerAndNotificationCardRenderOpaqueWireframeBorders() {
        val palette = Palettes.ALL.first()
        var capturedLogBorderColor: Color? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.TERMINAL,
                highContrastOverride = false,
            ) {
                val cs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                val lp = LocalLinkpoint.current
                capturedLogBorderColor = look.resolveInteractiveBorderColor(
                    color = cs.primary,
                    containerColor = cs.surfaceContainerLowest,
                )
                val notifStyle = resolveNotificationCardSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    isActive = true,
                    isUnread = true,
                    isCautionCard = false,
                    alertSeverity = NotificationAlertSeverity.WARNING,
                    successColor = lp.ok,
                )
                Column {
                    LinkpointStateBlock(
                        message = "No inventory items found",
                        title = "Region Offline",
                        kind = StateBlockKind.EMPTY,
                        diagnosticLog = "ERR 503: Region handshake timeout",
                        scrollable = false,
                        modifier = Modifier.testTag("terminal_state_block"),
                    )
                    LinkpointInlineStatusBanner(
                        feedback = AsyncActionFeedback.Error("Teleport failed"),
                        testTag = "terminal_inline_banner",
                    )
                    ThemedCard(
                        containerColor = notifStyle.containerColor,
                        border = notifStyle.border,
                        accentBarColor = notifStyle.accentBarColor,
                        modifier = Modifier.testTag("terminal_notification_card"),
                    ) {
                        Text("Warning notification")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("REGION OFFLINE").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("ERR 503: Region handshake timeout").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Teleport failed").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Warning notification").assertIsDisplayed()

        val stateBlockBorders = extractBorders(
            composeRule.onNodeWithTag("terminal_state_block").fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Terminal state block must render opaque 1.dp wireframe borders (card, icon box, and diagnostic log), got $stateBlockBorders",
            stateBlockBorders.count { it.width == 1.dp && it.color != null && it.color.alpha == 1.0f } >= 3,
        )
        assertTrue(
            "Terminal diagnostic log box must use primary wireframe border ($capturedLogBorderColor), got $stateBlockBorders",
            stateBlockBorders.any { it.width == 1.dp && it.color == capturedLogBorderColor },
        )

        val bannerBorders = extractBorders(
            composeRule.onNodeWithTag("terminal_inline_banner").fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Terminal inline status banner must render an opaque 1.dp wireframe border, got $bannerBorders",
            bannerBorders.any { it.width == 1.dp && it.color != null && it.color.alpha == 1.0f },
        )

        val notificationBorders = extractBorders(
            composeRule.onNodeWithTag("terminal_notification_card").fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Terminal notification card must render an opaque 1.dp wireframe border, got $notificationBorders",
            notificationBorders.any { it.width == 1.dp && it.color != null && it.color.alpha == 1.0f },
        )
    }
}
