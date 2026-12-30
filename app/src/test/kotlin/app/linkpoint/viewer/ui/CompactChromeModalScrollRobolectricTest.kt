package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveList
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class CompactChromeModalScrollRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun shouldScrollFavoriteWearablesChrome_respectsHeightFontScaleAndImeThresholds() {
        // Tall portrait with normal font scale keeps controls pinned.
        assertFalse(
            shouldScrollFavoriteWearablesChrome(
                availableHeight = 720.dp,
                effectiveFontScale = 1.0f,
                imeVisible = false,
            ),
        )
        // Compact landscape (< 420dp) folds controls into the list.
        assertTrue(
            shouldScrollFavoriteWearablesChrome(
                availableHeight = 360.dp,
                effectiveFontScale = 1.0f,
                imeVisible = false,
            ),
        )
        // IME open always folds controls into the list.
        assertTrue(
            shouldScrollFavoriteWearablesChrome(
                availableHeight = 720.dp,
                effectiveFontScale = 1.0f,
                imeVisible = true,
            ),
        )
        // Large accessibility font scale (>= 1.3x) folds controls on shorter screens (< 560dp).
        assertTrue(
            shouldScrollFavoriteWearablesChrome(
                availableHeight = 520.dp,
                effectiveFontScale = 1.5f,
                imeVisible = false,
            ),
        )
        // Large font scale on tall tablet keeps controls pinned.
        assertFalse(
            shouldScrollFavoriteWearablesChrome(
                availableHeight = 720.dp,
                effectiveFontScale = 1.5f,
                imeVisible = false,
            ),
        )
        // Non-finite font scale safely falls back to 1.0f.
        assertFalse(
            shouldScrollFavoriteWearablesChrome(
                availableHeight = 520.dp,
                effectiveFontScale = Float.NaN,
                imeVisible = false,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun themedDialog_compactLandscapeWithReserve_enablesUnifiedChromeScrollAndRendersAdaptiveList() {
        var observedUnifiedScroll = false
        val items = (1..8).map { "Row $it" }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedDialog(
                    title = "Compact Dialog",
                    subtitle = "Subtitle that consumes vertical header space",
                    onDismissRequest = {},
                    scrollableBody = false,
                    compactBodyHeaderReserve = 160.dp,
                    confirmButton = {
                        ThemedButton(onClick = {}) { Text("Confirm") }
                    },
                    dismissButton = {
                        ThemedButton(onClick = {}) { Text("Cancel") }
                    },
                ) {
                    observedUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                    CompactChromeAdaptiveList(
                        items = items,
                        key = { it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("compact_dialog_list"),
                    ) { row ->
                        Text(row)
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertTrue(
            "Expected ThemedDialog on 640x360dp with 160dp reserve to enable unified chrome scroll",
            observedUnifiedScroll,
        )
        val _ = composeRule.onNodeWithTag("compact_dialog_list").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Row 1").assertIsDisplayed()
    }

    @Test
    fun themedDialog_tallPortrait_keepsPinnedChromeByDefault() {
        var observedUnifiedScroll = true

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedDialog(
                    title = "Tall Portrait Dialog",
                    onDismissRequest = {},
                    scrollableBody = false,
                    compactBodyHeaderReserve = 120.dp,
                    dismissButton = {
                        ThemedButton(onClick = {}) { Text("Close") }
                    },
                ) {
                    observedUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                    Text("Body content")
                }
            }
        }

        composeRule.waitForIdle()
        assertFalse(
            "Expected ThemedDialog on 411x891dp portrait to keep pinned chrome",
            observedUnifiedScroll,
        )
        val _ = composeRule.onNodeWithText("Body content").assertIsDisplayed()
    }

    @Test
    fun transcriptList_insideUnboundedVerticalScroll_rendersWithoutCrashing() {
        val sampleMessages = listOf(
            TranscriptMessage(
                id = 1L,
                timestampMs = 1_000L,
                outgoing = false,
                senderHeader = "Maya Lin",
                bodyText = "Did you save the landmark?",
                senderId = UUID.fromString("11111111-1111-1111-1111-111111111111"),
                actionSenderName = "Maya Lin",
                isObject = false,
                isHistorical = false,
            ),
            TranscriptMessage(
                id = 2L,
                timestampMs = 2_000L,
                outgoing = true,
                senderHeader = "Jules Vance",
                bodyText = "Yes, right before disconnect.",
                senderId = UUID.fromString("22222222-2222-2222-2222-222222222222"),
                actionSenderName = "Jules Vance",
                isObject = false,
                isHistorical = false,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(width = 640.dp, height = 360.dp)) {
                    CompositionLocalProvider(LocalCompactChromeUnifiedScroll provides true) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState()),
                        ) {
                            TranscriptList(
                                messages = sampleMessages,
                                emptyMessage = "No messages",
                                clipboardLabel = "Chat",
                                rowTestTagPrefix = "test_transcript_row",
                                readOnly = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_transcript_list").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Did you save the landmark?", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Yes, right before disconnect.", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun inventoryDestinationFolderPickerDialog_compactLandscape_rendersAndSelectsFolder() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000701")
        val targetId = UUID.fromString("00000000-0000-4000-8000-000000000702")
        val rootFolder = InventoryFolder(id = rootId, parentId = UUID(0, 0), name = "My Inventory", typeDefault = 8, version = 1)
        val targetFolder = InventoryFolder(id = targetId, parentId = rootId, name = "Outfits Archive", typeDefault = -1, version = 1)
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(rootId to rootFolder, targetId to targetFolder),
        )
        var selectedFolderId: UUID? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryDestinationFolderPickerDialog(
                    title = "Move to folder",
                    inv = inv,
                    worldInput = host.worldInput,
                    candidateFolders = listOf(targetFolder),
                    filterTestTag = "test_dest_filter",
                    dialogTestTag = "test_dest_dialog",
                    onSelectFolder = { selectedFolderId = it.id },
                    onDismiss = {},
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Outfits Archive").assertIsDisplayed().performClick()
        assertEquals(targetId, selectedFolderId)
    }
}
