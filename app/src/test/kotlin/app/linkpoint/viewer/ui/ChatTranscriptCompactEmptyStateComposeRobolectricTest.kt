package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatTranscriptCompactEmptyStateComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun compactBoundedViewportWithHeaderRendersInlineEmptyStateAcrossDesktopPacks() {
        val packs = listOf("polished", "lcars", "win95", "stargate").map(LayoutPacks::byKey)
        var activePack: LayoutPack by mutableStateOf(packs.first())
        val palette = Palettes.byKey("ink")

        composeRule.setContent {
            key(activePack.key) {
                LinkpointTheme(palette = palette, layout = activePack) {
                    Box(modifier = Modifier.width(480.dp).height(160.dp)) {
                        TranscriptList(
                            messages = emptyList(),
                            emptyMessage = "Nothing yet.",
                            clipboardLabel = "Chat",
                            rowTestTagPrefix = "test_chat_",
                            readOnly = true,
                            headerContent = {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(80.dp)
                                        .testTag("compact_test_header"),
                                ) {
                                    Text("Reconnecting to simulator.")
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        for ((index, pack) in packs.withIndex()) {
            if (index > 0) {
                composeRule.runOnUiThread {
                    activePack = pack
                }
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("compact_test_header").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("chat_transcript_compact_empty_state").assertIsDisplayed()
            val emptyNode = composeRule.onNodeWithText("Nothing yet.")
            val _ = emptyNode.assertIsDisplayed()
            val bounds = emptyNode.fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Expected non-zero height for 'Nothing yet.' in pack '${pack.key}', got ${bounds.height}",
                bounds.height > 0f,
            )
        }
    }

    @Test
    fun compactBoundedViewportAtElevatedFontScaleKeepsEmptyMessageVisible() {
        val palette = Palettes.byKey("ink")
        val pack = LayoutPacks.byKey("polished")

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = palette, layout = pack) {
                    Box(modifier = Modifier.width(480.dp).height(160.dp)) {
                        TranscriptList(
                            messages = emptyList(),
                            emptyMessage = "Nothing yet.",
                            clipboardLabel = "Chat",
                            rowTestTagPrefix = "test_chat_",
                            readOnly = true,
                            headerContent = {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(72.dp),
                                ) {
                                    Text("Reconnecting to simulator.")
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_transcript_compact_empty_state").assertIsDisplayed()
        val emptyNode = composeRule.onNodeWithText("Nothing yet.")
        val _ = emptyNode.assertIsDisplayed()
        val bounds = emptyNode.fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Expected non-zero height for 'Nothing yet.' at 1.5x font scale, got ${bounds.height}",
            bounds.height > 0f,
        )
    }

    @Test
    fun tallBoundedViewportWithHeaderKeepsStandardStateBlockEmptyState() {
        val palette = Palettes.byKey("ink")
        val pack = LayoutPacks.byKey("polished")

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = pack) {
                Box(modifier = Modifier.width(480.dp).height(320.dp)) {
                    TranscriptList(
                        messages = emptyList(),
                        emptyMessage = "Nothing yet.",
                        clipboardLabel = "Chat",
                        rowTestTagPrefix = "test_chat_",
                        readOnly = true,
                        headerContent = {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(72.dp),
                            ) {
                                Text("Reconnecting to simulator.")
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("chat_transcript_compact_empty_state").assertDoesNotExist()
        val _ = composeRule.onNodeWithText("Nothing yet.").assertIsDisplayed()
    }
}
