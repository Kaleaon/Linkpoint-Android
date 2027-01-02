package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.Indication
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointFocusIndication
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FoundationControlSingleFocusRingComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun focusRingElementsForTag(tag: String): List<Modifier> = composeRule
        .onNodeWithTag(tag, useUnmergedTree = true)
        .fetchSemanticsNode()
        .layoutInfo
        .getModifierInfo()
        .map { it.modifier }
        .filter { it.javaClass.simpleName == "LinkpointFocusRingElement" }

    @Test
    fun winampSegmentedBarAndCompactIconButtonAvoidRedundantFocusRingElementWhileMaterialIconButtonsRetainIt() {
        val entries = listOf(
            SubViewEntry("eq", "EQ"),
            SubViewEntry("pl", "PL"),
        )
        var capturedIndication: Indication? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.WINAMP) {
                capturedIndication = LocalIndication.current
                Column {
                    ThemedSegmentedSubViewBar(
                        entries = entries,
                        selectedId = "eq",
                        onSelect = {},
                        testTagProvider = { "winamp_seg_${it.id}" },
                    )
                    ThemedIconButton(
                        onClick = {},
                        minSize = 32.dp,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("winamp_compact_icon_btn"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Compact action",
                        )
                    }
                    ThemedIconButton(
                        onClick = {},
                        minSize = 48.dp,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("winamp_standard_icon_btn"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = "Standard action",
                        )
                    }
                    ThemedIconButton(
                        onClick = {},
                        checked = false,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("winamp_toggle_icon_btn"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Star,
                            contentDescription = "Toggle action",
                        )
                    }
                }
            }
        }

        assertTrue(
            "LinkpointTheme must install LinkpointFocusIndication into LocalIndication",
            capturedIndication is LinkpointFocusIndication,
        )

        val segmentNode = composeRule.onNodeWithTag("winamp_seg_eq")
        val _ = segmentNode.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = segmentNode.assertIsFocused()
        assertEquals(
            "ThemedSegmentedSubViewBar segment must not attach redundant LinkpointFocusRingElement alongside LocalIndication",
            0,
            focusRingElementsForTag("winamp_seg_eq").size,
        )

        val compactNode = composeRule.onNodeWithTag("winamp_compact_icon_btn")
        val _ = compactNode.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = compactNode.assertIsFocused()
        assertEquals(
            "Compact ThemedIconButton (minSize < 40.dp) must not attach redundant LinkpointFocusRingElement alongside LocalIndication",
            0,
            focusRingElementsForTag("winamp_compact_icon_btn").size,
        )

        val standardNode = composeRule.onNodeWithTag("winamp_standard_icon_btn")
        val _ = standardNode.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = standardNode.assertIsFocused()
        assertEquals(
            "Standard ThemedIconButton (minSize >= 40.dp) must retain exactly one LinkpointFocusRingElement",
            1,
            focusRingElementsForTag("winamp_standard_icon_btn").size,
        )

        val toggleNode = composeRule.onNodeWithTag("winamp_toggle_icon_btn")
        val _ = toggleNode.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = toggleNode.assertIsFocused()
        assertEquals(
            "Toggle ThemedIconButton (checked != null) must retain exactly one LinkpointFocusRingElement",
            1,
            focusRingElementsForTag("winamp_toggle_icon_btn").size,
        )
    }

    @Test
    fun foundationControlsCreateSingleLocalIndicationNodePerControlWhileMaterialIconButtonsSkipLocalIndication() {
        var indicationNodesCreated = 0
        val spyLocalIndication = object : IndicationNodeFactory {
            override fun create(interactionSource: InteractionSource): DelegatableNode {
                indicationNodesCreated++
                return object : Modifier.Node() {}
            }

            override fun equals(other: Any?): Boolean = other === this

            override fun hashCode(): Int = System.identityHashCode(this)
        }

        val entries = listOf(
            SubViewEntry("eq", "EQ"),
            SubViewEntry("pl", "PL"),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.WINAMP) {
                CompositionLocalProvider(LocalIndication provides spyLocalIndication) {
                    Column {
                        ThemedSegmentedSubViewBar(
                            entries = entries,
                            selectedId = "eq",
                            onSelect = {},
                            testTagProvider = { "spy_seg_${it.id}" },
                        )
                        ThemedIconButton(
                            onClick = {},
                            minSize = 32.dp,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("spy_compact_icon_btn"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Compact spy action",
                            )
                        }
                        ThemedIconButton(
                            onClick = {},
                            minSize = 48.dp,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("spy_standard_icon_btn"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Search,
                                contentDescription = "Standard spy action",
                            )
                        }
                        ThemedIconButton(
                            onClick = {},
                            checked = false,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("spy_toggle_icon_btn"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Star,
                                contentDescription = "Toggle spy action",
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(
            "Expected exactly one LocalIndication node per Foundation control (2 segments + 1 compact icon button; 0 from M3 icon buttons)",
            3,
            indicationNodesCreated,
        )
    }
}
