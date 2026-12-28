package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.PIP_BOY_MIN_TOUCH_TARGET
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/**
 * Accessibility and touch-target regression tests for centralized Pip-Boy prompt primitives
 * ([PIP_BOY_MIN_TOUCH_TARGET], `PipBoyDecorativeGlyph`, `PipBoyTerminalPromptPrefix`,
 * `PipBoyBracketedLabel`) and all seven migrated Pip-Boy semantic sites plus 48dp inventory rows.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PipBoyPromptPrimitivesAndRowHeightRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("10000000-0000-4000-8000-000000000101")
    private val folderId = UUID.fromString("10000000-0000-4000-8000-000000000110")
    private val inboxFolderId = UUID.fromString("10000000-0000-4000-8000-000000000111")

    private val sampleFolder = InventoryFolder(folderId, rootId, "Gear Locker", -1, 1)
    private val sampleItem = InventoryItem(
        id = UUID.fromString("30000000-0000-4000-8000-000000000001"),
        parentId = folderId,
        name = "Vault Jumpsuit",
        assetType = InventoryActionLogic.ASSET_CLOTHING,
        invType = 5,
        description = "Standard issue",
        assetId = null,
        ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY,
    )
    private val inboxGift = InventoryItem(
        id = UUID.fromString("30000000-0000-4000-8000-000000000002"),
        parentId = inboxFolderId,
        name = "Nuka Cola Bottle",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "",
        assetId = null,
        ownerMask = InventoryItem.PERM_COPY,
    )

    private fun sampleInventoryState(): InventoryState = InventoryState(
        rootId = rootId,
        folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            folderId to sampleFolder,
            inboxFolderId to InventoryFolder(inboxFolderId, rootId, "Received Items", 50, 1),
        ),
        items = linkedMapOf(
            folderId to listOf(sampleItem),
            inboxFolderId to listOf(inboxGift),
        ),
        loaded = setOf(rootId, folderId, inboxFolderId),
    )

    @Suppress("UNCHECKED_CAST")
    private fun seedInventoryAndConnection(session: ViewerSession, state: InventoryState) {
        val invField = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }
        (invField.get(session) as MutableStateFlow<InventoryState>).value = state
        val stateField = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED
    }

    private fun mergedTextsOf(tag: String): List<String> {
        val config = composeRule.onNodeWithTag(tag).fetchSemanticsNode().config
        return if (SemanticsProperties.Text in config) {
            config[SemanticsProperties.Text].map { it.text }
        } else {
            emptyList()
        }
    }

    @Test
    fun pipBoyMinTouchTargetConstantMatchesAndroidFloor() {
        assertEquals(48.dp, PIP_BOY_MIN_TOUCH_TARGET)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun pipBoyFolderAndItemRowsEnforce48dpAndOmitCursorGlyphInSingleAndMultiSelect() {
        val inv = sampleInventoryState()
        var fontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("pipboy_green"),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    Column {
                        Box(Modifier.testTag("folder_single_host")) {
                            FolderRow(
                                folder = sampleFolder,
                                inv = inv,
                                showLocation = false,
                                isMultiSelectMode = false,
                                isFocused = true,
                                onOpen = {},
                                onOpenActions = {},
                            )
                        }
                        Box(Modifier.testTag("folder_multi_host")) {
                            FolderRow(
                                folder = sampleFolder,
                                inv = inv,
                                showLocation = false,
                                isMultiSelectMode = true,
                                isSelected = true,
                                onOpen = {},
                                onOpenActions = {},
                            )
                        }
                        Box(Modifier.testTag("item_single_host")) {
                            ItemRow(
                                item = sampleItem,
                                inv = inv,
                                showLocation = false,
                                isMultiSelectMode = false,
                                isFocused = true,
                                onPrimaryTap = {},
                                onOpenActions = {},
                            )
                        }
                        Box(Modifier.testTag("item_multi_host")) {
                            ItemRow(
                                item = sampleItem,
                                inv = inv,
                                showLocation = false,
                                isMultiSelectMode = true,
                                isSelected = true,
                                onPrimaryTap = {},
                                onOpenActions = {},
                            )
                        }
                    }
                }
            }
        }

        for (scale in listOf(1.0f, 1.5f)) {
            fontScale = scale
            composeRule.waitForIdle()

            // Every folder and item row meets >= 48dp even when trailingContent is null (multi-select).
            for (tag in listOf("folder_single_host", "folder_multi_host", "item_single_host", "item_multi_host")) {
                val _ = composeRule.onNodeWithTag(tag)
                    .assertIsDisplayed()
                    .assertHeightIsAtLeast(48.dp)
            }

            // Unmerged cursor nodes remain queryable by inventory_pipboy_cursor with no spoken text.
            val cursorNodes = composeRule.onAllNodes(
                androidx.compose.ui.test.hasTestTag("inventory_pipboy_cursor"),
                useUnmergedTree = true,
            ).fetchSemanticsNodes()
            assertEquals("Expected 4 inverted Pip-Boy cursor nodes at fontScale=$scale", 4, cursorNodes.size)
            cursorNodes.forEach { node ->
                assertFalse(
                    "Cursor node must not expose Text semantics at fontScale=$scale",
                    SemanticsProperties.Text in node.config,
                )
                assertFalse(
                    "Cursor node must not expose ContentDescription semantics at fontScale=$scale",
                    SemanticsProperties.ContentDescription in node.config,
                )
            }

            // Merged row semantics never include ">" cursor glyphs.
            val invertedRows = composeRule.onAllNodes(
                androidx.compose.ui.test.hasTestTag("inventory_pipboy_inverted_row"),
            ).fetchSemanticsNodes()
            assertEquals(4, invertedRows.size)
            invertedRows.forEach { rowNode ->
                val rowTexts = if (SemanticsProperties.Text in rowNode.config) {
                    rowNode.config[SemanticsProperties.Text].map { it.text }
                } else {
                    emptyList()
                }
                assertTrue("Expected non-empty merged text on inverted row", rowTexts.isNotEmpty())
                assertTrue(
                    "Merged row text must omit decorative '>' cursor (was $rowTexts)",
                    rowTexts.none { it.contains(">") },
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pipBoyInventoryCommandButtonsAndThumbTabsOmitDecorativeGlyphsInWideLayout() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        seedInventoryAndConnection(host.session, sampleInventoryState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("pipboy_green"),
                layout = LayoutPacks.PIP_BOY,
            ) {
                Box(Modifier.requiredSize(1024.dp, 768.dp)) {
                    InventoryScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        // Command buttons expose clean labels without '[' or ']' while keeping >= 48dp targets.
        for (buttonTag in listOf("inventory_pipboy_find_toggle", "inventory_sort_toggle", "inventory_pipboy_filter_toggle")) {
            val _ = composeRule.onNodeWithTag(buttonTag)
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val texts = mergedTextsOf(buttonTag)
            assertTrue("Expected spoken label for $buttonTag", texts.isNotEmpty())
            assertTrue(
                "Command button $buttonTag must omit '[' and ']' from TalkBack semantics (was $texts)",
                texts.none { it.contains("[") || it.contains("]") },
            )
        }

        // Thumb tabs expose clean labels without '>' while preserving prompt tag & inbox badge.
        val _ = composeRule.onNodeWithTag("inventory_tab_all")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
        val allTabTexts = mergedTextsOf("inventory_tab_all")
        assertTrue("Active inventory tab must omit '>' (was $allTabTexts)", allTabTexts.none { it.contains(">") })
        val _ = composeRule.onNodeWithTag("inventory_tab_all_pipboy_prompt", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_tab_inbox_pipboy_prompt", useUnmergedTree = true)
            .assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("inventory_tab_inbox_badge", useUnmergedTree = true)
            .assertIsDisplayed()

        // Switching tabs moves the cleared prompt node and keeps merged semantics clean.
        val _ = composeRule.onNodeWithTag("inventory_tab_inbox").performClick()
        composeRule.waitForIdle()
        val inboxTabTexts = mergedTextsOf("inventory_tab_inbox")
        assertTrue("Active inbox tab must omit '>' (was $inboxTabTexts)", inboxTabTexts.none { it.contains(">") })
        val _ = composeRule.onNodeWithTag("inventory_tab_inbox_pipboy_prompt", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_tab_all_pipboy_prompt", useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    fun pipBoySegmentedBarAndSettingsHeaderOmitDecorativeGlyphsWhileDefaultLayoutUnchanged() {
        val entries = listOf(
            SubViewEntry(id = "local", label = "Local"),
            SubViewEntry(id = "im", label = "Messages"),
        )

        var usePipBoy by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = if (usePipBoy) Palettes.byKey("pipboy_green") else Palettes.ALL.first(),
                layout = if (usePipBoy) LayoutPacks.PIP_BOY else LayoutPacks.DEFAULT,
            ) {
                Column {
                    ThemedSegmentedSubViewBar(
                        entries = entries,
                        selectedId = "local",
                        onSelect = {},
                        testTagProvider = { if (usePipBoy) "seg_${it.id}" else "default_seg_${it.id}" },
                    )
                    PresetGroupHeaderStrip(
                        family = PaletteFamily.TERMINAL_NEON,
                        count = 3,
                        modifier = Modifier.testTag(
                            if (usePipBoy) "pipboy_settings_group_header" else "default_settings_group_header",
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("seg_local")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertTextEquals("LOCAL")
        val _ = composeRule.onNodeWithTag("seg_local_pipboy_prompt", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("seg_im_pipboy_prompt", useUnmergedTree = true)
            .assertDoesNotExist()

        // PresetGroupHeaderIndicator.PIP_BOY_BRACKETS renders visually but exposes no spoken text.
        val indicatorNode = composeRule
            .onNodeWithTag("preset_group_indicator_pip_boy", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertNull(
            "PIP_BOY_BRACKETS indicator must not expose Text semantics",
            if (SemanticsProperties.Text in indicatorNode.config) indicatorNode.config[SemanticsProperties.Text] else null,
        )
        assertNull(
            "PIP_BOY_BRACKETS indicator must not expose ContentDescription semantics",
            if (SemanticsProperties.ContentDescription in indicatorNode.config) {
                indicatorNode.config[SemanticsProperties.ContentDescription]
            } else {
                null
            },
        )
        val headerTexts = mergedTextsOf("pipboy_settings_group_header")
        assertTrue(
            "Settings group header must omit '[::]' from merged semantics (was $headerTexts)",
            headerTexts.none { it.contains("[::]") || it.contains("[") || it.contains("]") },
        )

        // Default layout pack does not compose Pip-Boy prompt or bracket indicators.
        usePipBoy = false
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("default_seg_local")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertTextEquals("Local")
        composeRule.onNodeWithTag("default_seg_local_pipboy_prompt", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("preset_group_indicator_pip_boy", useUnmergedTree = true)
            .assertDoesNotExist()
    }
}
