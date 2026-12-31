package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TerminalBorderSpecResolutionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun extractBorderColors(layoutInfo: LayoutInfo): List<Color> {
        val out = mutableListOf<LayoutInfo>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(layoutInfo)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            out += current
            val childrenMethod = runCatching { current.javaClass.getMethod("getChildren\$ui_release") }.getOrNull()
                ?: runCatching { current.javaClass.getMethod("getChildren") }.getOrNull()
            val children = childrenMethod?.invoke(current) as? List<*>
            children?.filterIsInstance<LayoutInfo>()?.let(queue::addAll)
        }
        return out.flatMap { info ->
            info.getModifierInfo().mapNotNull { modInfo ->
                val modifier = modInfo.modifier
                if (!modifier.javaClass.name.contains("BorderModifier")) return@mapNotNull null
                val brushField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
                    .mapNotNull { cls -> runCatching { cls.getDeclaredField("brush") }.getOrNull() }
                    .firstOrNull() ?: return@mapNotNull null
                brushField.isAccessible = true
                (brushField.get(modifier) as? SolidColor)?.value
            }
        }
    }

    @Test
    fun resolveThemedBorderSpecUsesTerminalPrimaryInsteadOfOutlineVariant() {
        val ink = Palettes.byKey("ink")
        val cs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL)
        val extra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL)
        val look = LookResolver.resolve(LayoutPacks.TERMINAL, cs, extra)

        val spec = resolveThemedBorderSpec(look)
        assertEquals(Color(0xFF6CFF9A), spec.color)
        assertNotEquals(cs.outlineVariant, spec.color)
        assertTrue(spec.width >= look.controlBorderWidth)
    }

    @Test
    fun themedBorderAndOutlinedButtonRenderTerminalPrimaryBorder() {
        val ink = Palettes.byKey("ink")
        val cs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL)

        composeRule.setContent {
            LinkpointTheme(palette = ink, layout = LayoutPacks.TERMINAL) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .themedBorder()
                        .testTag("terminal_default_border_box"),
                )
                ThemedButton(
                    onClick = {},
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier.testTag("terminal_outlined_button"),
                ) {
                    Text("Action")
                }
            }
        }
        composeRule.waitForIdle()

        val boxBorders = extractBorderColors(
            composeRule.onNodeWithTag("terminal_default_border_box").fetchSemanticsNode().layoutInfo,
        )
        assertTrue("Expected Terminal primary border on default themedBorder box, got $boxBorders", cs.primary in boxBorders)
        assertFalse("Expected no outlineVariant border on default themedBorder box, got $boxBorders", cs.outlineVariant in boxBorders)

        val buttonBorders = extractBorderColors(
            composeRule.onNodeWithTag("terminal_outlined_button").fetchSemanticsNode().layoutInfo,
        )
        assertTrue("Expected Terminal primary border on enabled OUTLINED button, got $buttonBorders", cs.primary in buttonBorders)
        assertFalse("Expected no outlineVariant border on enabled OUTLINED button, got $buttonBorders", cs.outlineVariant in buttonBorders)
    }
}
