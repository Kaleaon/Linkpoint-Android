package app.linkpoint.viewer.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.inventory.LinkBulkOperationResult
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitCategoryFolderNode
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.model.ScriptDialogMacroStep
import app.linkpoint.core.model.ScriptDialogMacroStepKind
import app.linkpoint.core.model.TerraformAction
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.HudToolbarActionIds
import app.linkpoint.viewer.data.HudToolbarLayoutSettings
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.ScriptDialogMacro
import app.linkpoint.viewer.data.ShoppingWishlistBudgetCalculator
import app.linkpoint.viewer.data.ShoppingWishlistItem
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.data.WishlistDecision
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LinkifiedMessageText
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.HudOption
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class FocusAutoScrollAndPlainChatComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun linkpointBringIntoViewOnFocusScrollsOffscreenChildInto320dpViewport() {
        lateinit var scrollState: ScrollState

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                scrollState = rememberScrollState()
                Row(
                    modifier = Modifier
                        .width(320.dp)
                        .horizontalScroll(scrollState)
                        .testTag("test_horizontal_strip"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    repeat(8) { index ->
                        ThemedButton(
                            onClick = {},
                            modifier = Modifier
                                .defaultMinSize(minWidth = 96.dp, minHeight = 48.dp)
                                .linkpointBringIntoViewOnFocus()
                                .testTag("strip_item_$index"),
                        ) {
                            Text("Item $index")
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(0, scrollState.value)
        assertTrue("Strip must overflow a 320dp viewport", scrollState.maxValue > 0)

        val lastItem = composeRule.onNodeWithTag("strip_item_7")
        val _ = lastItem.requestFocus()
        composeRule.waitForIdle()

        val _ = lastItem.assertIsFocused()
        assertTrue(
            "Focusing the last off-screen item must advance ScrollState.value (was ${scrollState.value})",
            scrollState.value > 0,
        )
        val stripBounds = composeRule.onNodeWithTag("test_horizontal_strip").getUnclippedBoundsInRoot()
        val itemBounds = lastItem.getUnclippedBoundsInRoot()
        assertTrue(
            "Focused item right edge (${itemBounds.right}) should be brought within strip right edge (${stripBounds.right})",
            itemBounds.right <= stripBounds.right + 1.dp,
        )
    }

    @Test
    fun linkpointBringIntoViewOnFocusReturnsUnchangedModifierWhenDisabled() {
        val base = Modifier.testTag("disabled_probe")
        var resolved: Modifier? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val candidate = base.linkpointBringIntoViewOnFocus(enabled = false)
                resolved = candidate
                Box(modifier = candidate)
            }
        }

        composeRule.waitForIdle()
        assertSame(base, resolved)
    }

    @Test
    fun hairlineThemedChipInsideHorizontalScrollStripScrollsOffscreenItemInto320dpViewportOnFocus() {
        lateinit var scrollState: ScrollState

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.RULE_RAIL,
            ) {
                scrollState = rememberScrollState()
                LinkpointHorizontalScrollStrip(
                    modifier = Modifier
                        .width(320.dp)
                        .testTag("hairline_chip_strip"),
                    scrollState = scrollState,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    repeat(8) { index ->
                        ThemedChip(
                            onClick = {},
                            selected = index == 0,
                            label = { Text("Filter $index") },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 96.dp)
                                .testTag("hairline_chip_$index"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(0, scrollState.value)
        assertTrue("Hairline chip strip must overflow a 320dp viewport", scrollState.maxValue > 0)

        val lastChip = composeRule.onNodeWithTag("hairline_chip_7")
        val _ = lastChip.requestFocus()
        composeRule.waitForIdle()

        val _ = lastChip.assertIsFocused()
        assertTrue(
            "Focusing the last off-screen hairline chip must advance ScrollState.value (was ${scrollState.value})",
            scrollState.value > 0,
        )
        val stripBounds = composeRule.onNodeWithTag("hairline_chip_strip").getUnclippedBoundsInRoot()
        val chipBounds = lastChip.getUnclippedBoundsInRoot()
        assertTrue(
            "Focused hairline chip left edge (${chipBounds.left}) should be within strip left edge (${stripBounds.left})",
            chipBounds.left >= stripBounds.left - 1.dp,
        )
        assertTrue(
            "Focused hairline chip right edge (${chipBounds.right}) should be within strip right edge (${stripBounds.right})",
            chipBounds.right <= stripBounds.right + 1.dp,
        )
    }

    @Test
    fun pipBoyInventoryThumbTabsScrollsLastOffscreenTabInto320dpViewportOnFocus() {
        val entries = listOf(
            SubViewEntry(id = "all", label = "All"),
            SubViewEntry(id = "recent", label = "Recent"),
            SubViewEntry(id = "worn", label = "Worn"),
            SubViewEntry(id = "inbox", label = "Inbox"),
            SubViewEntry(id = "marketplace", label = "Marketplace"),
            SubViewEntry(id = "library", label = "Library"),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.width(320.dp)) {
                    PipBoyInventoryThumbTabs(
                        entries = entries,
                        activeSubId = "all",
                        inboxCount = 2,
                        onSelect = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val libraryTab = composeRule.onNodeWithTag("inventory_tab_library")
        val _ = libraryTab.requestFocus()
        composeRule.waitForIdle()

        val _ = libraryTab.assertIsFocused()
        val stripBounds = composeRule.onNodeWithTag("inventory_pipboy_thumb_tabs").getUnclippedBoundsInRoot()
        val tabBounds = libraryTab.getUnclippedBoundsInRoot()
        assertTrue(
            "Focused library tab right edge (${tabBounds.right}) should be within strip right edge (${stripBounds.right})",
            tabBounds.right <= stripBounds.right + 1.dp,
        )
    }

    @Test
    fun plainLinkifiedMessageTextFocusesOpensCopyMenuWithDirectionCenterAndCopiesMessage() {
        val raw = "Plain flip-phone chat line without links."

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 320.dp, height = 533.dp)) {
                    LinkifiedMessageText(
                        messageId = "plain-msg-center",
                        rawText = raw,
                        onLinkClick = {},
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        // Plain chat bubbles keep full text width with no trailing icon button.
        composeRule.onNodeWithTag("chat_link_menu_trigger").assertDoesNotExist()

        val textNode = composeRule.onNodeWithText(raw)
        val _ = textNode.requestFocus()
        composeRule.waitForIdle()
        val _ = textNode.assertIsFocused()

        val _ = textNode.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_link_copy_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_copy_message_action")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val clipboard = ApplicationProvider
            .getApplicationContext<Context>()
            .getSystemService(ClipboardManager::class.java)
        assertEquals(raw, clipboard?.primaryClip?.getItemAt(0)?.text?.toString())
    }

    @Test
    fun plainLinkifiedMessageTextOpensCopyMenuWithEnterSpacebarAndMenuKeys() {
        val activationKeys = listOf(Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.Menu)
        val activeCase = mutableIntStateOf(0)

        composeRule.setContent {
            val idx = activeCase.intValue
            val raw = "Plain message activation test $idx"
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 320.dp, height = 533.dp)) {
                    key(idx) {
                        LinkifiedMessageText(
                            messageId = "plain-msg-key-$idx",
                            rawText = raw,
                            onLinkClick = {},
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        activationKeys.forEachIndexed { idx, key ->
            activeCase.intValue = idx
            composeRule.waitForIdle()

            val raw = "Plain message activation test $idx"
            val textNode = composeRule.onNodeWithText(raw)
            val _ = textNode.requestFocus()
            composeRule.waitForIdle()
            val _ = textNode.assertIsFocused()

            val _ = textNode.performKeyInput { pressKey(key) }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("chat_link_copy_menu").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("chat_copy_message_action").assertIsDisplayed()
        }
    }

    @Test
    fun plainLinkifiedMessageTextPreservesTalkBackCustomAction() {
        val raw = "Plain message with TalkBack action."

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 320.dp, height = 533.dp)) {
                    LinkifiedMessageText(
                        messageId = "plain-msg-a11y",
                        rawText = raw,
                        onLinkClick = {},
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("plain_msg_container"),
                    )
                }
            }
        }

        val container = composeRule.onNodeWithTag("plain_msg_container")
        val actions = container.fetchSemanticsNode().config.getOrElseNullable(SemanticsActions.CustomActions) { null }
        assertTrue("Expected TalkBack copy custom action on message container", !actions.isNullOrEmpty())
        assertTrue(actions!!.first().action())
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_link_copy_menu").assertIsDisplayed()
    }

    @Test
    fun chatEmojiPickerTabsScrollsOffscreenCategoryTabInto320dpViewportOnFocus() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalCompactChromeUnifiedScroll provides false) {
                    Box(modifier = Modifier.size(width = 320.dp, height = 533.dp)) {
                        ChatEmojiPickerSheet(
                            recentShortcodes = emptyList(),
                            onSelectEmoji = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val objectsTab = composeRule.onNodeWithTag("chat_emoji_tab_objects")
        val _ = objectsTab.requestFocus()
        composeRule.waitForIdle()

        val _ = objectsTab.assertIsFocused()
        val stripBounds = composeRule.onNodeWithTag("chat_emoji_picker_tabs").getUnclippedBoundsInRoot()
        val tabBounds = objectsTab.getUnclippedBoundsInRoot()
        assertTrue(
            "Focused emoji category tab right edge (${tabBounds.right}) should be within strip right edge (${stripBounds.right})",
            tabBounds.right <= stripBounds.right + 1.dp,
        )
    }

    @Test
    fun scriptDialogShortcutDeckScrollsOffscreenMacroAndPinnedChipsInto320dpViewportOnFocus() {
        val objectId = UUID.randomUUID()
        val labels = listOf("Singles", "Cuddles", "Adjust", "Props", "Texture", "Security")
        val dialog = ScriptDialog(
            objectId = objectId,
            objectName = "Cozy Lounge Sofa",
            ownerName = "Maya Linden",
            message = "Choose a pose:",
            channel = -4242,
            imageId = UUID(0, 0),
            buttons = labels,
        )
        val macros = List(5) { idx ->
            ScriptDialogMacro(
                id = UUID.randomUUID(),
                name = "Evening Lounge $idx",
                objectId = objectId,
                objectName = dialog.objectName,
                ownerId = dialog.ownerId,
                steps = listOf(ScriptDialogMacroStep(ScriptDialogMacroStepKind.BUTTON, "Singles")),
                updatedAtEpochMs = 1_000L + idx,
            )
        }
        val worldInput = WorldInputController()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.width(320.dp)) {
                    ScriptDialogInteractionContent(
                        dialog = dialog,
                        worldInput = worldInput,
                        isConnected = true,
                        onSelectButton = {},
                        onSubmitText = { false },
                        pinnedLabels = labels,
                        onTogglePin = {},
                        macros = macros,
                        onRunMacro = {},
                        onDeleteMacro = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val lastMacroChip = composeRule.onNodeWithTag("script_dialog_macro_chip_4")
        val _ = lastMacroChip.requestFocus()
        composeRule.waitForIdle()

        val _ = lastMacroChip.assertIsFocused()
        val macroRowBounds = composeRule.onNodeWithTag("script_dialog_macro_row").getUnclippedBoundsInRoot()
        val macroChipBounds = lastMacroChip.getUnclippedBoundsInRoot()
        assertTrue(
            "Focused macro chip right edge (${macroChipBounds.right}) should be within strip right edge (${macroRowBounds.right})",
            macroChipBounds.right <= macroRowBounds.right + 1.dp,
        )

        val lastPinnedChip = composeRule.onNodeWithTag("script_dialog_pinned_chip_5")
        val _ = lastPinnedChip.requestFocus()
        composeRule.waitForIdle()

        val _ = lastPinnedChip.assertIsFocused()
        val pinnedRowBounds = composeRule.onNodeWithTag("script_dialog_pinned_row").getUnclippedBoundsInRoot()
        val pinnedChipBounds = lastPinnedChip.getUnclippedBoundsInRoot()
        assertTrue(
            "Focused pinned chip right edge (${pinnedChipBounds.right}) should be within strip right edge (${pinnedRowBounds.right})",
            pinnedChipBounds.right <= pinnedRowBounds.right + 1.dp,
        )
    }

    @Test
    fun terrainSculptUtilityStripScrollsOffscreenBrushSizeInto320dpViewportOnFocus() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier
                        .width(320.dp)
                        .testTag("terrain_320_viewport"),
                ) {
                    TerrainSculptDockedPanel(
                        action = TerraformAction.RAISE,
                        brushSize = 0,
                        radiusMeters = 4f,
                        strengthFraction = 0.25f,
                        cameraMode = false,
                        sampleMode = false,
                        lockedHeightMeters = null,
                        canTerraform = true,
                        regionBlocksTerraform = false,
                        onSelectAction = {},
                        onSelectBrushSize = {},
                        onRadiusChange = {},
                        onStrengthChange = {},
                        onCameraModeChange = {},
                        onToggleSampleMode = {},
                        onClearLockedHeight = {},
                        onHaptic = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val largeSizeChip = composeRule.onNodeWithTag("terrain_sculpt_size_2")
        val _ = largeSizeChip.requestFocus()
        composeRule.waitForIdle()

        val _ = largeSizeChip.assertIsFocused()
        val viewportBounds = composeRule.onNodeWithTag("terrain_320_viewport").getUnclippedBoundsInRoot()
        val sizeBounds = largeSizeChip.getUnclippedBoundsInRoot()
        assertTrue(
            "Focused brush size button right edge (${sizeBounds.right}) should be within 320dp viewport right edge (${viewportBounds.right})",
            sizeBounds.right <= viewportBounds.right + 1.dp,
        )
    }

    @Test
    fun scriptDialogCustomAccessibilityActionsInvokePinUnpinAndDeleteMacro() {
        val objectId = UUID.randomUUID()
        val dialog = ScriptDialog(
            objectId = objectId,
            objectName = "Cozy Lounge Sofa",
            ownerName = "Maya Linden",
            message = "Choose a pose:",
            channel = -4242,
            imageId = UUID(0, 0),
            buttons = listOf("Singles", "Cuddles", "Adjust"),
        )
        val macro = ScriptDialogMacro(
            id = UUID.randomUUID(),
            name = "Book Read",
            objectId = objectId,
            objectName = dialog.objectName,
            ownerId = dialog.ownerId,
            steps = listOf(ScriptDialogMacroStep(ScriptDialogMacroStepKind.BUTTON, "Singles")),
            updatedAtEpochMs = 1_000L,
        )
        val worldInput = WorldInputController()
        var pinnedLabels by mutableStateOf(emptyList<String>())
        val deletedMacros = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScriptDialogInteractionContent(
                    dialog = dialog,
                    worldInput = worldInput,
                    isConnected = true,
                    onSelectButton = {},
                    onSubmitText = { false },
                    pinnedLabels = pinnedLabels,
                    onTogglePin = { label ->
                        pinnedLabels = if (label in pinnedLabels) {
                            pinnedLabels - label
                        } else {
                            pinnedLabels + label
                        }
                    },
                    macros = listOf(macro),
                    onRunMacro = {},
                    onDeleteMacro = { deletedMacros += it.name },
                )
            }
        }

        composeRule.waitForIdle()

        // Dialog button exposes "Pin Singles" custom accessibility action.
        val buttonActions = composeRule
            .onNodeWithTag("script_dialog_button_0")
            .fetchSemanticsNode()
            .config
            .getOrElseNullable(SemanticsActions.CustomActions) { null }
        val pinAction = buttonActions?.firstOrNull { it.label == "Pin Singles" }
        assertTrue("Expected 'Pin Singles' custom action on dialog button", pinAction != null)
        assertTrue(pinAction!!.action())
        composeRule.waitForIdle()
        assertEquals(listOf("Singles"), pinnedLabels)

        // Pinned chip exposes "Unpin Singles" custom accessibility action.
        val pinnedActions = composeRule
            .onNodeWithTag("script_dialog_pinned_chip_0")
            .fetchSemanticsNode()
            .config
            .getOrElseNullable(SemanticsActions.CustomActions) { null }
        val unpinAction = pinnedActions?.firstOrNull { it.label == "Unpin Singles" }
        assertTrue("Expected 'Unpin Singles' custom action on pinned chip", unpinAction != null)
        assertTrue(unpinAction!!.action())
        composeRule.waitForIdle()
        assertEquals(emptyList<String>(), pinnedLabels)

        // Macro chip exposes "Delete macro Book Read" custom accessibility action.
        val macroActions = composeRule
            .onNodeWithTag("script_dialog_macro_chip_0")
            .fetchSemanticsNode()
            .config
            .getOrElseNullable(SemanticsActions.CustomActions) { null }
        val deleteAction = macroActions?.firstOrNull { it.label == "Delete macro Book Read" }
        assertTrue("Expected 'Delete macro Book Read' custom action on macro chip", deleteAction != null)
        assertTrue(deleteAction!!.action())
        composeRule.waitForIdle()
        assertEquals(emptyList<String>(), deletedMacros)
        val _ = composeRule.onNodeWithTag("script_dialog_macro_delete_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("Book Read"), deletedMacros)
    }

    @Test
    fun scriptDialogOmitsCustomAccessibilityActionsWhenSecondaryHandlersAreNull() {
        val objectId = UUID.randomUUID()
        val dialog = ScriptDialog(
            objectId = objectId,
            objectName = "Cozy Lounge Sofa",
            ownerName = "Maya Linden",
            message = "Choose a pose:",
            channel = -4242,
            imageId = UUID(0, 0),
            buttons = listOf("Singles", "Cuddles"),
        )
        val macro = ScriptDialogMacro(
            id = UUID.randomUUID(),
            name = "Book Read",
            objectId = objectId,
            objectName = dialog.objectName,
            ownerId = dialog.ownerId,
            steps = listOf(ScriptDialogMacroStep(ScriptDialogMacroStepKind.BUTTON, "Singles")),
            updatedAtEpochMs = 1_000L,
        )
        val worldInput = WorldInputController()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScriptDialogInteractionContent(
                    dialog = dialog,
                    worldInput = worldInput,
                    isConnected = true,
                    onSelectButton = {},
                    onSubmitText = { false },
                    pinnedLabels = listOf("Singles"),
                    onTogglePin = null,
                    macros = listOf(macro),
                    onRunMacro = {},
                    onDeleteMacro = null,
                )
            }
        }

        composeRule.waitForIdle()

        val macroActions = composeRule
            .onNodeWithTag("script_dialog_macro_chip_0")
            .fetchSemanticsNode()
            .config
            .getOrElseNullable(SemanticsActions.CustomActions) { null }
        assertTrue("Macro chip must not register custom actions when onDeleteMacro is null", macroActions.isNullOrEmpty())

        val pinnedActions = composeRule
            .onNodeWithTag("script_dialog_pinned_chip_0")
            .fetchSemanticsNode()
            .config
            .getOrElseNullable(SemanticsActions.CustomActions) { null }
        assertTrue("Pinned chip must not register custom actions when onUnpinLabel is null", pinnedActions.isNullOrEmpty())
    }

    @Test
    fun inventoryHygieneTabRowScrollsLastOffscreenTabInto320dpViewportOnFocus() {
        val rootId = UUID.fromString("00000000-0000-0000-0000-000000000101")
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = null,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1),
            ),
            items = emptyMap(),
            loaded = setOf(rootId),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.width(320.dp)) {
                    InventoryHygieneSheetContent(
                        inv = state,
                        crawlProgress = InventoryCrawlProgress(isCrawling = false),
                        activeWornItemIds = emptySet(),
                        isConnected = true,
                        isMutationBusy = false,
                        onScanRemainingFolders = {},
                        onJumpToFolder = {},
                        onJumpToItem = {},
                        onTrashTargetsWithUndo = { _, _ -> },
                        onReplaceLinkBatches = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                        onDeleteLinks = { LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                        onDismiss = {},
                        scanDispatcher = Dispatchers.Unconfined,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val stripBounds = composeRule.onNodeWithTag("inventory_hygiene_tab_row").getUnclippedBoundsInRoot()
        val lastTab = composeRule.onNodeWithTag(InventoryHygieneTab.DEMOS.testTag)
        val initialBounds = lastTab.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected last hygiene tab right edge (${initialBounds.right}) to overflow 320dp strip (${stripBounds.right})",
            initialBounds.right > stripBounds.right,
        )

        val _ = lastTab.requestFocus()
        composeRule.waitForIdle()

        val _ = lastTab.assertIsFocused()
        val focusedBounds = lastTab.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected focused hygiene tab left edge (${focusedBounds.left}) within strip left edge (${stripBounds.left})",
            focusedBounds.left >= stripBounds.left - 1.dp,
        )
        assertTrue(
            "Expected focused hygiene tab right edge (${focusedBounds.right}) within strip right edge (${stripBounds.right})",
            focusedBounds.right <= stripBounds.right + 1.dp,
        )
    }

    @Test
    fun outfitsBreadcrumbBarScrollsOffscreenAncestorInto320dpViewportOnFocus() {
        val ids = List(5) { UUID.randomUUID() }
        val names = listOf("Formal Wear", "Evening Gowns", "Seasonal Gala", "Winter Ball", "Current Look")
        val trail = ids.mapIndexed { index, id ->
            OutfitCategoryFolderNode(
                folder = InventoryFolder(
                    id = id,
                    parentId = if (index == 0) null else ids[index - 1],
                    name = names[index],
                    typeDefault = -1,
                    version = 1,
                ),
                parentId = if (index == 0) ids[0] else ids[index - 1],
                relativePath = names.take(index + 1).joinToString("/"),
            )
        }
        val lastClickableAncestorId = ids[ids.lastIndex - 1]

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.width(320.dp)) {
                    OutfitsBreadcrumbBar(
                        breadcrumbTrail = trail,
                        onNavigateRoot = {},
                        onNavigateUp = {},
                        onNavigateToCategory = {},
                        testTagPrefix = "outfits_focus",
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val stripBounds = composeRule.onNodeWithTag("outfits_focus_breadcrumb_strip").getUnclippedBoundsInRoot()
        val targetSegment = composeRule.onNodeWithTag("outfits_focus_breadcrumb_segment_$lastClickableAncestorId")
        val initialBounds = targetSegment.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected ancestor breadcrumb right edge (${initialBounds.right}) to overflow 320dp strip (${stripBounds.right})",
            initialBounds.right > stripBounds.right,
        )

        val _ = targetSegment.requestFocus()
        composeRule.waitForIdle()

        val _ = targetSegment.assertIsFocused()
        val focusedBounds = targetSegment.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected focused breadcrumb left edge (${focusedBounds.left}) within strip left edge (${stripBounds.left})",
            focusedBounds.left >= stripBounds.left - 1.dp,
        )
        assertTrue(
            "Expected focused breadcrumb right edge (${focusedBounds.right}) within strip right edge (${stripBounds.right})",
            focusedBounds.right <= stripBounds.right + 1.dp,
        )
    }

    @Test
    fun outfitsCategoryQuickChipsRowScrollsLastOffscreenChipInto320dpViewportOnFocus() {
        val rootId = UUID.randomUUID()
        val categories = listOf("Casual", "Formal", "Cyberpunk", "Fantasy", "Sci-Fi", "Seasonal")
            .map { name ->
                val id = UUID.randomUUID()
                OutfitCategoryFolderNode(
                    folder = InventoryFolder(id = id, parentId = rootId, name = name, typeDefault = -1, version = 1),
                    parentId = rootId,
                    relativePath = name,
                )
            }
        val lastCategoryId = categories.last().folder.id

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.width(320.dp)) {
                    OutfitsCategoryQuickChipsRow(
                        topLevelCategories = categories,
                        activeTopLevelCategoryId = null,
                        onSelectRoot = {},
                        onSelectCategory = {},
                        testTagPrefix = "outfits_chips_focus",
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val stripBounds = composeRule.onNodeWithTag("outfits_chips_focus_category_chips_row").getUnclippedBoundsInRoot()
        val lastChip = composeRule.onNodeWithTag("outfits_chips_focus_category_chip_$lastCategoryId")
        val initialBounds = lastChip.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected last category chip right edge (${initialBounds.right}) to overflow 320dp strip (${stripBounds.right})",
            initialBounds.right > stripBounds.right,
        )

        val _ = lastChip.requestFocus()
        composeRule.waitForIdle()

        val _ = lastChip.assertIsFocused()
        val focusedBounds = lastChip.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected focused category chip left edge (${focusedBounds.left}) within strip left edge (${stripBounds.left})",
            focusedBounds.left >= stripBounds.left - 1.dp,
        )
        assertTrue(
            "Expected focused category chip right edge (${focusedBounds.right}) within strip right edge (${stripBounds.right})",
            focusedBounds.right <= stripBounds.right + 1.dp,
        )
    }

    @Test
    fun shoppingWishlistCategoryChipsScrollLastOffscreenChipInto320dpViewportOnFocus() {
        val categories = listOf("Accessories", "Dresses", "Footwear", "Hairstyles", "Jewelry", "Outerwear")
        val items = categories.mapIndexed { idx, category ->
            ShoppingWishlistItem(
                id = "wish-$idx",
                title = "$category Sample",
                creatorName = "Studio $idx",
                priceLinden = 250,
                storeSlurl = "secondlife://Shop/128/128/25",
                category = category,
                decision = WishlistDecision.CONSIDERING,
                createdAtMs = 1_000L + idx,
                updatedAtMs = 1_000L + idx,
            )
        }
        val budgetRollup = ShoppingWishlistBudgetCalculator.calculate(
            items = items,
            ledger = emptyList(),
            config = LindenSpendGuardrailConfig(dailyCapLinden = 1_000),
            nowMs = 10_000L,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 320.dp, height = 533.dp)) {
                    ShoppingWishlistDrawerContent(
                        items = items,
                        budgetRollup = budgetRollup,
                        statusMessage = null,
                        onWearDemo = {},
                        onOpenDemoPicker = {},
                        onTeleport = {},
                        onToggleDecision = { _, _ -> },
                        onRemoveItem = {},
                        onLaunchBuyTour = {},
                        onRequestTrashSkipped = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val stripBounds = composeRule.onNodeWithTag("shopping_wishlist_category_strip").getUnclippedBoundsInRoot()
        val lastChip = composeRule.onNodeWithTag("shopping_wishlist_category_Outerwear")
        val initialBounds = lastChip.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected last wishlist category chip right edge (${initialBounds.right}) to overflow 320dp strip (${stripBounds.right})",
            initialBounds.right > stripBounds.right,
        )

        val _ = lastChip.requestFocus()
        composeRule.waitForIdle()

        val _ = lastChip.assertIsFocused()
        val focusedBounds = lastChip.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected focused wishlist chip left edge (${focusedBounds.left}) within strip left edge (${stripBounds.left})",
            focusedBounds.left >= stripBounds.left - 1.dp,
        )
        assertTrue(
            "Expected focused wishlist chip right edge (${focusedBounds.right}) within strip right edge (${stripBounds.right})",
            focusedBounds.right <= stripBounds.right + 1.dp,
        )
    }

    @Test
    fun worldCamFlyActionClusterCustomizedBottomStripScrollsOffscreenButtonInto320dpViewportOnFocus() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val fakeRenderer = FakeWorldRenderEngine()
        val customBottomButtons = listOf(
            HudToolbarActionIds.CORE_POSTURE,
            HudToolbarActionIds.CORE_CAM,
            HudToolbarActionIds.CORE_SIT,
            HudToolbarActionIds.CORE_FLY,
            HudToolbarActionIds.TOOL_PHOTOTOOLS,
            HudToolbarActionIds.TOOL_EEP,
            HudToolbarActionIds.TOOL_OUTFITS,
        )
        val customLayout = HudToolbarLayoutSettings(bottomButtons = customBottomButtons)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val up = remember { MutableInteractionSource() }
                val down = remember { MutableInteractionSource() }
                Box(modifier = Modifier.size(width = 320.dp, height = 533.dp)) {
                    WorldCamFlyActionCluster(
                        host = app.host,
                        renderer = fakeRenderer,
                        bottomSlots = WorldHudSlotLayout.resolve(ThumbstickPlacement.LEFT),
                        extraHudPadH = 0.dp,
                        trailingDrawerClearance = 0.dp,
                        hudBottomClearance = 0.dp,
                        inputEnabled = true,
                        chatMiniFeedExpanded = false,
                        displayedHud = null,
                        rlvaCanShowHud = true,
                        hudPanExpanded = false,
                        onHudPanExpandedChange = {},
                        hudEditLayoutMode = false,
                        onHudEditLayoutModeChange = {},
                        onHudScalePercentChange = {},
                        isNarrowActionStack = true,
                        maxClusterWidthDp = 280.dp,
                        actionChipMinHeight = HUD_MIN_TOUCH_TARGET,
                        isSeated = false,
                        isFlying = false,
                        isConnected = true,
                        isGroundSitting = false,
                        parcelAllowsFly = true,
                        rlvaCanFly = true,
                        rlvaCanSitGround = true,
                        rlvaCanUnsit = true,
                        hapticsEnabled = false,
                        scriptControls = ScriptControlState(),
                        upInteraction = up,
                        downInteraction = down,
                        onPulseVerticalStep = {},
                        onCancelVerticalStep = {},
                        camMode = CameraMode.ORBIT,
                        touchFirePressed = false,
                        onTouchFirePressedChange = {},
                        camControlsExpanded = false,
                        onToggleCameraControls = {},
                        isCameraDecoupled = false,
                        localHoverHeight = 0f,
                        visibleHudIds = emptyList(),
                        wornHuds = listOf(HudOption(localId = 101L, pointId = 35, label = "HUD", pointName = "Center")),
                        detachedSessionHuds = emptyList(),
                        onOpenHudMenu = {},
                        onSizeChanged = { _, _ -> },
                        toolbarLayout = customLayout,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val stripBounds = composeRule.onNodeWithTag("world_bottom_action_strip").getUnclippedBoundsInRoot()
        val lastButton = composeRule.onNodeWithTag("world_toolbar_bottom_${HudToolbarActionIds.TOOL_OUTFITS}")
        val initialBounds = lastButton.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected last custom bottom HUD button right edge (${initialBounds.right}) to overflow strip (${stripBounds.right})",
            initialBounds.right > stripBounds.right,
        )

        val _ = lastButton.requestFocus()
        composeRule.waitForIdle()

        val _ = lastButton.assertIsFocused()
        val focusedBounds = lastButton.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected focused HUD button left edge (${focusedBounds.left}) within strip left edge (${stripBounds.left})",
            focusedBounds.left >= stripBounds.left - 1.dp,
        )
        assertTrue(
            "Expected focused HUD button right edge (${focusedBounds.right}) within strip right edge (${stripBounds.right})",
            focusedBounds.right <= stripBounds.right + 1.dp,
        )
    }
}
