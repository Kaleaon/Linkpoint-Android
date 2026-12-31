package app.linkpoint.viewer.ui

import app.linkpoint.feature.inventory.R as InventoryR
import app.linkpoint.feature.social.R as SocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.chat.ChatDigestResult
import app.linkpoint.core.chat.ChatDigestTier
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.GestureStep
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.chat.ChatDigestUiState
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.audioCombinedClickable
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Robolectric Compose accessibility tests verifying WCAG 2.2 SC 4.1.2, SC 2.4.3, and SC 2.1.1
 * semantics across `Modifier.audioCombinedClickable`, `ChatScreen`, `GesturesScreen`,
 * `InfoScreens`, `InventoryGridAndRecents`, and `ChatIntelligenceUi`.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ClickableModifiersAccessibilityComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val filterDispatcher = UnconfinedTestDispatcher()

    private fun containsDescendantTag(
        node: SemanticsNode,
        tag: String,
    ): Boolean {
        for (child in node.children) {
            if (child.config.getOrNull(SemanticsProperties.TestTag) == tag) {
                return true
            }
            if (containsDescendantTag(child, tag)) {
                return true
            }
        }
        return false
    }

    @Test
    fun audioCombinedClickableExposesRoleLabelsSingleCustomActionAndPreservesNullLongClick() {
        var clicks = 0
        var longClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .audioCombinedClickable(
                                onClickLabel = "Open item",
                                onLongClickLabel = "Select items",
                                onClick = { clicks++ },
                                onLongClick = { longClicks++ },
                            )
                            .testTag("combined_with_long"),
                    )
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .audioCombinedClickable(
                                onClickLabel = "Open draggable item",
                                onClick = { clicks++ },
                                onLongClick = null,
                            )
                            .testTag("combined_drag_only"),
                    )
                }
            }
        }

        val withLongNode = composeRule.onNodeWithTag("combined_with_long").fetchSemanticsNode()
        assertEquals(Role.Button, withLongNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals("Open item", withLongNode.config.getOrNull(SemanticsActions.OnClick)?.label)
        assertEquals("Select items", withLongNode.config.getOrNull(SemanticsActions.OnLongClick)?.label)
        val customActions = withLongNode.config.getOrNull(SemanticsActions.CustomActions).orEmpty()
        assertEquals(listOf("Select items"), customActions.map { it.label })
        assertTrue(customActions.single().action())
        assertEquals(1, longClicks)

        val dragOnlyNode = composeRule.onNodeWithTag("combined_drag_only").fetchSemanticsNode()
        assertEquals(Role.Button, dragOnlyNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals("Open draggable item", dragOnlyNode.config.getOrNull(SemanticsActions.OnClick)?.label)
        assertNull(dragOnlyNode.config.getOrNull(SemanticsActions.OnLongClick))
        assertTrue(dragOnlyNode.config.getOrNull(SemanticsActions.CustomActions).isNullOrEmpty())
    }

    @Test
    fun chatMessageBubbleAvoidsNestedClickablesAndExposesSiblingActionsButtonAndCustomAction() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val peerId = UUID.randomUUID()
        val msg = ChatEntry(
            id = 55L,
            kind = ChatKind.LOCAL,
            fromId = peerId,
            fromName = "Alice Resident",
            text = "Meet at secondlife://Sandbox/128/128/24",
            outgoing = false,
            timestampMs = 1_000L,
        ).toTranscriptMessage()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                TranscriptList(
                    messages = listOf(msg),
                    emptyMessage = "Empty",
                    clipboardLabel = "Chat",
                    rowTestTagPrefix = "chat_message_row_",
                    onOpenProfile = { _, _ -> },
                )
            }
        }

        val bubbleNode = composeRule.onNodeWithTag("chat_message_row_55", useUnmergedTree = true).fetchSemanticsNode()
        assertNull(
            "Chat message bubble must not wrap interactive children in a clickable container",
            bubbleNode.config.getOrNull(SemanticsActions.OnClick),
        )
        val expectedActionLabel = app.getString(SocialR.string.social_chat_message_actions)
        val bubbleCustomActions = bubbleNode.config.getOrNull(SemanticsActions.CustomActions).orEmpty()
        assertEquals(listOf(expectedActionLabel), bubbleCustomActions.map { it.label })

        val actionsHeader = composeRule.onNodeWithTag("chat_message_row_actions_55")
        val _ = actionsHeader.assertHeightIsAtLeast(48.dp)
        val headerNode = actionsHeader.fetchSemanticsNode()
        assertEquals(Role.Button, headerNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals(expectedActionLabel, headerNode.config.getOrNull(SemanticsActions.OnClick)?.label)
        assertEquals(expectedActionLabel, headerNode.config.getOrNull(SemanticsActions.OnLongClick)?.label)
        assertFalse(
            "Sibling actions header must not wrap the message bubble",
            containsDescendantTag(headerNode, "chat_message_row_55"),
        )

        // CustomAccessibilityAction on the bubble opens the message action sheet without touch.
        assertTrue(bubbleCustomActions.single().action())
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_message_action_sheet").assertExists()
    }

    @Test
    fun gestureRowsExposeRoleLabelsSelectedStateCustomActionAndFlatNonNestedControls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val waveId = UUID.randomUUID()
        val clapId = UUID.randomUUID()
        val active = listOf(
            ActiveGesture(
                itemId = waveId,
                assetId = UUID.randomUUID(),
                name = "Dance Wave",
                trigger = "/wave",
                steps = listOf(GestureStep.Chat("Hi!")),
                loaded = true,
            ),
        )
        val inv = listOf(
            InventoryItem(
                id = clapId,
                parentId = UUID.randomUUID(),
                name = "Quiet Clap",
                assetType = InventoryActionLogic.ASSET_GESTURE,
                invType = 20,
                description = "Gentle applause",
                assetId = UUID.randomUUID(),
            ),
        )
        var playedActive = 0
        var playedInv = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GesturesScreenContent(
                    activeGestures = active,
                    inventoryGestures = inv,
                    onPlayActive = { playedActive++ },
                    onPlayInventory = { playedInv++ },
                    filterDispatcher = filterDispatcher,
                )
            }
        }
        composeRule.waitForIdle()

        val activeRow = composeRule.onNodeWithTag("gesture_active_row_$waveId")
        val _ = activeRow.assertHeightIsAtLeast(48.dp)
        val activeNode = activeRow.fetchSemanticsNode()
        assertEquals(Role.Button, activeNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals(false, activeNode.config.getOrNull(SemanticsProperties.Selected))
        assertEquals(
            app.getString(UiComponentsR.string.world_gestures_play_cd, "Dance Wave"),
            activeNode.config.getOrNull(SemanticsActions.OnClick)?.label,
        )
        val selectWaveLabel = app.getString(UiComponentsR.string.world_gestures_select_item_cd, "Dance Wave")
        assertEquals(selectWaveLabel, activeNode.config.getOrNull(SemanticsActions.OnLongClick)?.label)
        val activeCustomActions = activeNode.config.getOrNull(SemanticsActions.CustomActions).orEmpty()
        assertEquals(listOf(selectWaveLabel), activeCustomActions.map { it.label })
        assertFalse(
            "Active gesture row body must not nest sibling Play button",
            containsDescendantTag(activeNode, "gesture_play_$waveId"),
        )
        assertFalse(
            "Active gesture row body must not nest sibling Edit button",
            containsDescendantTag(activeNode, "gesture_edit_$waveId"),
        )

        // Tapping outside selection mode plays the gesture (no no-op click).
        val _ = activeRow.performClick()
        composeRule.waitForIdle()
        assertEquals(1, playedActive)

        val invRow = composeRule.onNodeWithTag("gesture_inv_row_$clapId")
        val _ = invRow.assertHeightIsAtLeast(48.dp)
        val invNode = invRow.fetchSemanticsNode()
        assertEquals(Role.Button, invNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals(false, invNode.config.getOrNull(SemanticsProperties.Selected))
        val selectClapLabel = app.getString(UiComponentsR.string.world_gestures_select_item_cd, "Quiet Clap")
        assertEquals(listOf(selectClapLabel), invNode.config.getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label })
        assertFalse(
            "Inventory gesture row body must not nest sibling Edit button",
            containsDescendantTag(invNode, "gesture_inv_edit_$clapId"),
        )
        val _ = invRow.performClick()
        composeRule.waitForIdle()
        assertEquals(1, playedInv)

        // Invoking the CustomAccessibilityAction enters selection mode with waveId selected.
        assertTrue(activeCustomActions.single().action())
        composeRule.waitForIdle()

        val selectedActiveNode = composeRule.onNodeWithTag("gesture_active_row_$waveId").fetchSemanticsNode()
        assertEquals(true, selectedActiveNode.config.getOrNull(SemanticsProperties.Selected))
        assertEquals(selectWaveLabel, selectedActiveNode.config.getOrNull(SemanticsActions.OnClick)?.label)
        assertFalse(
            "Active gesture row body must not nest sibling selection checkbox",
            containsDescendantTag(selectedActiveNode, "gesture_select_checkbox_$waveId"),
        )
    }

    @Test
    fun inventoryListAndGridRowsExposeRoleLabelsCustomActionsAndPreserveCrossPaneDrag() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rootId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        val folder = InventoryFolder(
            id = folderId,
            parentId = rootId,
            name = "Outfits",
            typeDefault = -1,
            version = 1,
        )
        val item = InventoryItem(
            id = itemId,
            parentId = folderId,
            name = "Blue Jacket",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(
                    id = rootId,
                    parentId = null,
                    name = "My Inventory",
                    typeDefault = 8,
                    version = 1,
                ),
                folderId to folder,
            ),
            items = mapOf(folderId to listOf(item)),
        )
        var multiSelectEntered = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    FolderRow(
                        folder = folder,
                        inv = inv,
                        showLocation = false,
                        isHighlighted = true,
                        onOpen = {},
                        onOpenActions = {},
                        onEnterMultiSelect = { multiSelectEntered++ },
                    )
                    ItemRow(
                        item = item,
                        inv = inv,
                        showLocation = false,
                        enableCrossPaneDrag = true,
                        onPrimaryTap = {},
                        onOpenActions = {},
                        onEnterMultiSelect = { multiSelectEntered++ },
                    )
                    FolderGridCard(
                        host = app.host,
                        folder = folder,
                        inv = inv,
                        showLocation = false,
                        onOpen = {},
                        onOpenActions = {},
                        onEnterMultiSelect = { multiSelectEntered++ },
                    )
                    ItemGridCard(
                        host = app.host,
                        item = item,
                        inv = inv,
                        showLocation = false,
                        enableCrossPaneDrag = false,
                        onPrimaryTap = {},
                        onOpenActions = {},
                        onEnterMultiSelect = { multiSelectEntered++ },
                    )
                }
            }
        }

        val openFolderLabel = app.getString(R.string.inventory_open_folder_action)
        val openItemLabel = app.getString(R.string.inventory_open_item_action)
        val selectItemsLabel = app.getString(InventoryR.string.inventory_multi_select_toggle)

        val folderRowNode = composeRule.onNodeWithTag("inventory_highlighted_row").fetchSemanticsNode()
        assertEquals(Role.Button, folderRowNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals(openFolderLabel, folderRowNode.config.getOrNull(SemanticsActions.OnClick)?.label)
        assertEquals(selectItemsLabel, folderRowNode.config.getOrNull(SemanticsActions.OnLongClick)?.label)
        val folderCustom = folderRowNode.config.getOrNull(SemanticsActions.CustomActions).orEmpty()
        assertEquals(listOf(selectItemsLabel), folderCustom.map { it.label })
        assertTrue(folderCustom.single().action())
        assertEquals(1, multiSelectEntered)

        val gridFolderNode = composeRule.onNodeWithTag("inventory_grid_folder_$folderId").fetchSemanticsNode()
        assertEquals(Role.Button, gridFolderNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals(openFolderLabel, gridFolderNode.config.getOrNull(SemanticsActions.OnClick)?.label)
        assertEquals(selectItemsLabel, gridFolderNode.config.getOrNull(SemanticsActions.OnLongClick)?.label)
        assertEquals(
            listOf(selectItemsLabel),
            gridFolderNode.config.getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label },
        )

        val gridItemNode = composeRule.onNodeWithTag("inventory_grid_item_$itemId").fetchSemanticsNode()
        assertEquals(Role.Button, gridItemNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals(openItemLabel, gridItemNode.config.getOrNull(SemanticsActions.OnClick)?.label)
        assertEquals(selectItemsLabel, gridItemNode.config.getOrNull(SemanticsActions.OnLongClick)?.label)
        assertEquals(
            listOf(selectItemsLabel),
            gridItemNode.config.getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label },
        )
    }

    @Test
    fun itemGridCardPreservesNullLongClickWhenCrossPaneDragEnabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rootId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        val item = InventoryItem(
            id = itemId,
            parentId = rootId,
            name = "Draggable Hat",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(
                    id = rootId,
                    parentId = null,
                    name = "My Inventory",
                    typeDefault = 8,
                    version = 1,
                ),
            ),
            items = mapOf(rootId to listOf(item)),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ItemGridCard(
                    host = app.host,
                    item = item,
                    inv = inv,
                    showLocation = false,
                    enableCrossPaneDrag = true,
                    onPrimaryTap = {},
                    onOpenActions = {},
                )
            }
        }

        val node = composeRule.onNodeWithTag("inventory_grid_item_$itemId").fetchSemanticsNode()
        assertEquals(Role.Button, node.config.getOrNull(SemanticsProperties.Role))
        assertEquals(
            app.getString(R.string.inventory_open_item_action),
            node.config.getOrNull(SemanticsActions.OnClick)?.label,
        )
        assertNull(node.config.getOrNull(SemanticsActions.OnLongClick))
        assertTrue(node.config.getOrNull(SemanticsActions.CustomActions).isNullOrEmpty())
    }

    @Test
    fun chatDigestSlurlRowExposesButtonRoleWithoutDuplicateTrailingIconLabel() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val slurl = "secondlife://Ahern/128/128/24"
        var openedSlurl: String? = null
        var expanded by mutableStateOf(true)
        val digest = ChatDigestResult(
            threadKey = "local",
            bullets = emptyList(),
            mentions = emptyList(),
            slurls = listOf(slurl),
            speakerCount = 2,
            messageCount = 5,
            tier = ChatDigestTier.EXTRACTIVE_FALLBACK,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatCatchUpDigestCard(
                    state = ChatDigestUiState.Ready(
                        digest = digest,
                        unreadCount = 5,
                        expanded = expanded,
                    ),
                    onToggleExpanded = { expanded = !expanded },
                    onOpenSlurl = { openedSlurl = it },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("chat_digest_card_slurls_chip").performClick()
        composeRule.waitForIdle()

        val openSlurlLabel = app.getString(R.string.chat_ai_digest_open_slurl_cd)
        val slurlRow = composeRule.onNodeWithTag("chat_digest_card_slurl_0")
        val _ = slurlRow.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val slurlNode = slurlRow.fetchSemanticsNode()
        assertEquals(Role.Button, slurlNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals(openSlurlLabel, slurlNode.config.getOrNull(SemanticsActions.OnClick)?.label)

        // Trailing OpenInNew icon must be decorative (contentDescription = null) so TalkBack
        // does not repeat the SLURL action label.
        val unmergedSlurlNode = composeRule.onNodeWithTag("chat_digest_card_slurl_0", useUnmergedTree = true)
            .fetchSemanticsNode()
        val duplicateDescCount = unmergedSlurlNode.children.count { child ->
            child.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(openSlurlLabel) == true
        }
        assertEquals(0, duplicateDescCount)

        val _ = slurlRow.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(slurl, openedSlurl)
        assertNotNull(openedSlurl)
    }
}
