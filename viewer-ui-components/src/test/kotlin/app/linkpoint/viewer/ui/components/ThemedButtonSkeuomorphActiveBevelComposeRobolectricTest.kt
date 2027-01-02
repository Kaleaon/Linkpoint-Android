package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ThemedButtonSkeuomorphActiveBevelComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun collectSubtreeModifiers(rootLayoutInfo: LayoutInfo): List<Modifier> {
        val modifiers = mutableListOf<Modifier>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(rootLayoutInfo)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            for (info in current.getModifierInfo()) {
                modifiers.add(info.modifier)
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
        return modifiers
    }

    private fun collectRoundedBevels(tag: String): List<RoundedTactileBevelElement> {
        val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
        val _ = node.assertExists()
        return collectSubtreeModifiers(node.fetchSemanticsNode().layoutInfo)
            .filterIsInstance<RoundedTactileBevelElement>()
    }

    private fun collectRetroBevels(tag: String): List<Bevel3DFrameElement> {
        val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
        val _ = node.assertExists()
        return collectSubtreeModifiers(node.fetchSemanticsNode().layoutInfo)
            .filterIsInstance<Bevel3DFrameElement>()
    }

    @Test
    fun skeuomorphThemedButton_depressesBevelWhenCheckedSelectedOrPressed() {
        var checked by mutableStateOf<Boolean?>(null)
        var selected by mutableStateOf<Boolean?>(null)
        var enabled by mutableStateOf(true)
        var variant by mutableStateOf(ThemedButtonVariant.PRIMARY)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                ThemedButton(
                    onClick = {},
                    variant = variant,
                    enabled = enabled,
                    checked = checked,
                    selected = selected,
                    playInteractionSound = false,
                    modifier = Modifier.testTag("skeuo_btn"),
                ) {
                    Text("Toggle")
                }
            }
        }

        // Inactive and unpressed -> raised
        composeRule.waitForIdle()
        val idleBevel = collectRoundedBevels("skeuo_btn").single()
        assertTrue("Inactive unpressed Skeuomorph ThemedButton must be raised", idleBevel.raised)
        assertTrue("Enabled Skeuomorph ThemedButton must forward enabled = true", idleBevel.enabled)

        // Pressed while inactive -> depressed, then raised again on release
        val buttonNode = composeRule.onNodeWithTag("skeuo_btn")
        val _ = buttonNode.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertFalse(
            "Pressed Skeuomorph ThemedButton must be depressed",
            collectRoundedBevels("skeuo_btn").single().raised,
        )
        val _ = buttonNode.performTouchInput { up() }
        composeRule.waitForIdle()
        assertTrue(
            "Released inactive Skeuomorph ThemedButton must return to raised",
            collectRoundedBevels("skeuo_btn").single().raised,
        )

        // checked == true -> depressed
        checked = true
        selected = null
        composeRule.waitForIdle()
        assertFalse(
            "Checked Skeuomorph ThemedButton must be depressed",
            collectRoundedBevels("skeuo_btn").single().raised,
        )

        // selected == true -> depressed
        checked = null
        selected = true
        composeRule.waitForIdle()
        assertFalse(
            "Selected Skeuomorph ThemedButton must be depressed",
            collectRoundedBevels("skeuo_btn").single().raised,
        )

        // Disabled while active -> depressed and enabled == false
        enabled = false
        composeRule.waitForIdle()
        val disabledActiveBevel = collectRoundedBevels("skeuo_btn").single()
        assertFalse(
            "Disabled active Skeuomorph ThemedButton must remain depressed",
            disabledActiveBevel.raised,
        )
        assertFalse(
            "Disabled active Skeuomorph ThemedButton must forward enabled = false",
            disabledActiveBevel.enabled,
        )

        // Disabled while inactive -> raised and enabled == false
        checked = false
        selected = null
        composeRule.waitForIdle()
        val disabledInactiveBevel = collectRoundedBevels("skeuo_btn").single()
        assertTrue(
            "Disabled inactive Skeuomorph ThemedButton must remain raised",
            disabledInactiveBevel.raised,
        )
        assertFalse(
            "Disabled inactive Skeuomorph ThemedButton must forward enabled = false",
            disabledInactiveBevel.enabled,
        )

        // TONAL and OUTLINED also depress when active; TEXT attaches no RoundedTactileBevelElement
        enabled = true
        checked = true
        selected = null
        for (nonTextVariant in listOf(ThemedButtonVariant.TONAL, ThemedButtonVariant.OUTLINED)) {
            variant = nonTextVariant
            composeRule.waitForIdle()
            val variantBevel = collectRoundedBevels("skeuo_btn").single()
            assertFalse(
                "Active Skeuomorph $nonTextVariant ThemedButton must be depressed",
                variantBevel.raised,
            )
        }

        variant = ThemedButtonVariant.TEXT
        composeRule.waitForIdle()
        assertEquals(
            "Skeuomorph TEXT ThemedButton must not attach RoundedTactileBevelElement",
            0,
            collectRoundedBevels("skeuo_btn").size,
        )
    }

    @Test
    fun win95AndWinampThemedButton_preserveSharpRetroBevelWithoutActiveDepression() {
        var activePack by mutableStateOf(LayoutPacks.WIN95)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = activePack,
            ) {
                Column {
                    ThemedButton(
                        onClick = {},
                        checked = true,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("retro_checked_btn"),
                    ) {
                        Text("Checked")
                    }
                    ThemedButton(
                        onClick = {},
                        selected = true,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("retro_selected_btn"),
                    ) {
                        Text("Selected")
                    }
                    ThemedButton(
                        onClick = {},
                        variant = ThemedButtonVariant.TEXT,
                        checked = true,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("retro_text_btn"),
                    ) {
                        Text("Text")
                    }
                }
            }
        }

        for (pack in listOf(LayoutPacks.WIN95, LayoutPacks.WINAMP)) {
            activePack = pack
            composeRule.waitForIdle()

            for (tag in listOf("retro_checked_btn", "retro_selected_btn")) {
                assertEquals(
                    "${pack.key} $tag must not attach RoundedTactileBevelElement",
                    0,
                    collectRoundedBevels(tag).size,
                )
                val idleRetroBevel = collectRetroBevels(tag).single()
                assertFalse(
                    "${pack.key} unpressed $tag must preserve raised sharp bevel3DFrame",
                    idleRetroBevel.sunken,
                )
            }
            assertEquals(
                "${pack.key} TEXT ThemedButton must not attach Bevel3DFrameElement",
                0,
                collectRetroBevels("retro_text_btn").size,
            )

            val checkedNode = composeRule.onNodeWithTag("retro_checked_btn")
            val _ = checkedNode.performTouchInput { down(center) }
            composeRule.waitForIdle()
            assertTrue(
                "${pack.key} pressed ThemedButton must sink sharp bevel3DFrame",
                collectRetroBevels("retro_checked_btn").single().sunken,
            )
            val _ = checkedNode.performTouchInput { up() }
            composeRule.waitForIdle()
            assertFalse(
                "${pack.key} released ThemedButton must restore raised sharp bevel3DFrame",
                collectRetroBevels("retro_checked_btn").single().sunken,
            )
        }
    }
}
