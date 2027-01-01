package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ScriptDebugState
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.model.ScriptDialogMacroReplayState
import app.linkpoint.core.model.ScriptDialogMacroStep
import app.linkpoint.core.model.ScriptDialogMacroStepKind
import app.linkpoint.core.net.ChatType
import app.linkpoint.viewer.data.InventorySmartCollection
import app.linkpoint.viewer.data.InventorySmartCollectionStore
import app.linkpoint.viewer.data.LslChannelMacro
import app.linkpoint.viewer.data.ScriptDialogMacro
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioCombinedClickable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Robolectric Compose tests verifying hardware keypad and D-pad accessibility for
 * [Modifier.audioCombinedClickable] (`Key.Menu` and `Key.SoftLeft` shortcuts + opt-out) and all
 * five formerly long-press-only management controls across inventory smart collections, script
 * dialogs, and the script debug console.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class KeypadLongClickAccessibilityComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun audioCombinedClickableDispatchesMenuAndSoftLeftWithAudioAndRespectsGuardsAndOptOut() {
        val playedSounds = mutableListOf<UiInteractionSound>()
        var longClicks = 0
        var optOutLongClicks = 0
        var disabledLongClicks = 0
        val parentReceivedKeys = mutableListOf<Key>()

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { playedSounds += it }) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(
                        modifier = Modifier.onKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown) {
                                parentReceivedKeys += event.key
                                true
                            } else {
                                false
                            }
                        },
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .audioCombinedClickable(
                                    role = Role.Button,
                                    onClickLabel = "Open",
                                    onLongClickLabel = "Manage",
                                    longClickSound = UiInteractionSound.SELECTION_TICK,
                                    onClick = {},
                                    onLongClick = { longClicks++ },
                                )
                                .testTag("keypad_enabled_long"),
                        )
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .audioCombinedClickable(
                                    role = Role.Button,
                                    onClickLabel = "Open",
                                    onClick = {},
                                    onLongClick = null,
                                )
                                .testTag("keypad_null_long"),
                        )
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .audioCombinedClickable(
                                    role = Role.Button,
                                    onClickLabel = "Open",
                                    onLongClickLabel = "Manage",
                                    enableLongClickKeypadShortcut = false,
                                    onClick = {},
                                    onLongClick = { optOutLongClicks++ },
                                )
                                .testTag("keypad_opt_out"),
                        )
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .audioCombinedClickable(
                                    role = Role.Button,
                                    enabled = false,
                                    onClickLabel = "Open",
                                    onLongClickLabel = "Manage",
                                    onClick = {},
                                    onLongClick = { disabledLongClicks++ },
                                )
                                .testTag("keypad_disabled"),
                        )
                    }
                }
            }
        }

        val enabledNode = composeRule.onNodeWithTag("keypad_enabled_long")
        val _ = enabledNode.requestFocus().assertIsFocused()

        // Unmodified Key.Menu and Key.SoftLeft invoke wrappedLongClick with audio feedback and consume the event.
        val _ = enabledNode.performKeyInput { pressKey(Key.Menu) }
        val _ = enabledNode.performKeyInput { pressKey(Key.SoftLeft) }
        composeRule.waitForIdle()
        assertEquals(2, longClicks)
        assertEquals(
            listOf(UiInteractionSound.SELECTION_TICK, UiInteractionSound.SELECTION_TICK),
            playedSounds,
        )
        assertTrue("Consumed Menu/SoftLeft events must not bubble to parent", parentReceivedKeys.isEmpty())

        // Modified Key.Menu (Ctrl+Menu) must not trigger long-click and must bubble to parent.
        val _ = enabledNode.performKeyInput {
            withKeyDown(Key.CtrlLeft) {
                pressKey(Key.Menu)
            }
        }
        composeRule.waitForIdle()
        assertEquals(2, longClicks)
        assertTrue("Modified Ctrl+Menu must bubble to parent", Key.Menu in parentReceivedKeys)

        // onLongClick = null must not intercept Key.Menu or Key.SoftLeft.
        parentReceivedKeys.clear()
        val nullLongNode = composeRule.onNodeWithTag("keypad_null_long")
        val _ = nullLongNode.requestFocus().assertIsFocused()
        val _ = nullLongNode.performKeyInput { pressKey(Key.Menu) }
        val _ = nullLongNode.performKeyInput { pressKey(Key.SoftLeft) }
        composeRule.waitForIdle()
        assertEquals(listOf(Key.Menu, Key.SoftLeft), parentReceivedKeys)

        // enableLongClickKeypadShortcut = false must not invoke onLongClick and must let parent handle Menu/SoftLeft.
        parentReceivedKeys.clear()
        val optOutNode = composeRule.onNodeWithTag("keypad_opt_out")
        val _ = optOutNode.requestFocus().assertIsFocused()
        val _ = optOutNode.performKeyInput { pressKey(Key.Menu) }
        val _ = optOutNode.performKeyInput { pressKey(Key.SoftLeft) }
        composeRule.waitForIdle()
        assertEquals(0, optOutLongClicks)
        assertEquals(listOf(Key.Menu, Key.SoftLeft), parentReceivedKeys)
        assertEquals(0, disabledLongClicks)
    }

    @Test
    fun inventorySmartCollectionsStripSupportsDpadFocusTrailingManageButtonAndKeypadShortcuts() {
        val starter = InventorySmartCollectionStore.STARTER_PRESETS.first()
        val custom = InventorySmartCollection(
            id = "custom_rp_outfits",
            name = "Roleplay Outfits",
            isStarter = false,
        )
        val toggled = mutableListOf<String>()
        val managed = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventorySmartCollectionsStrip(
                    presets = listOf(starter, custom),
                    activePresetId = null,
                    enabled = true,
                    onTogglePreset = { toggled += it.id },
                    onManagePreset = { managed += it.id },
                )
            }
        }
        composeRule.waitForIdle()

        // Starter preset remains read-only: no manage button, and Menu/SoftLeft do not open manage dialog.
        composeRule.onNodeWithTag("inventory_smart_collection_manage_${starter.id}").assertDoesNotExist()
        val starterChip = composeRule.onNodeWithTag("inventory_smart_collection_chip_${starter.id}")
        val _ = starterChip.requestFocus().assertIsFocused()
        val _ = starterChip.performKeyInput { pressKey(Key.Menu) }
        val _ = starterChip.performKeyInput { pressKey(Key.SoftLeft) }
        composeRule.waitForIdle()
        assertTrue(managed.isEmpty())

        // Custom preset chip exposes trailing >=48dp manage button and responds to Menu/SoftLeft.
        val customChip = composeRule.onNodeWithTag("inventory_smart_collection_chip_${custom.id}")
        val manageButton = composeRule.onNodeWithTag("inventory_smart_collection_manage_${custom.id}")
        val _ = manageButton
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        val _ = customChip.requestFocus().assertIsFocused()
        val _ = customChip.performKeyInput { pressKey(Key.Menu) }
        val _ = customChip.performKeyInput { pressKey(Key.SoftLeft) }
        composeRule.waitForIdle()
        assertEquals(listOf(custom.id, custom.id), managed)

        // D-pad Right moves focus from custom chip to its trailing manage button, and Enter activates it.
        val _ = customChip.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        val _ = manageButton.assertIsFocused()
        val _ = manageButton.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        assertEquals(listOf(custom.id, custom.id, custom.id), managed)
    }

    @Test
    fun scriptDialogControlsSupportDpadFocusButtonsAndMenuSoftLeftShortcuts() {
        val objectId = UUID.randomUUID()
        val dialog = ScriptDialog(
            objectId = objectId,
            objectName = "Cozy Lounge Sofa",
            ownerName = "Maya Linden",
            message = "Choose a pose:",
            channel = -4242,
            imageId = UUID(0, 0),
            buttons = listOf("Singles", "Cuddles", "Stand"),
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
        var pinnedLabels by mutableStateOf(listOf("Cuddles"))
        val deletedMacros = mutableListOf<String>()
        var isConnected by mutableStateOf(true)
        var replayState by mutableStateOf<ScriptDialogMacroReplayState>(ScriptDialogMacroReplayState.Idle)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScriptDialogInteractionContent(
                    dialog = dialog,
                    worldInput = worldInput,
                    isConnected = isConnected,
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
                    macroReplayState = replayState,
                )
            }
        }
        composeRule.waitForIdle()

        // 1. Grid button: trailing >=48dp pin button + D-pad focus + Enter + Menu/SoftLeft.
        val gridButton = composeRule.onNodeWithTag("script_dialog_button_0")
        val gridPinButton = composeRule.onNodeWithTag("script_dialog_button_pin_0")
        val _ = gridPinButton
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        val _ = gridButton.requestFocus().assertIsFocused()
        val _ = gridButton.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        val _ = gridPinButton.assertIsFocused()
        val _ = gridPinButton.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertTrue("Singles" in pinnedLabels)

        // Menu key on grid button unpins "Singles", SoftLeft re-pins "Singles".
        val _ = gridButton.requestFocus().assertIsFocused()
        val _ = gridButton.performKeyInput { pressKey(Key.Menu) }
        composeRule.waitForIdle()
        assertTrue("Singles" !in pinnedLabels)

        val _ = gridButton.performKeyInput { pressKey(Key.SoftLeft) }
        composeRule.waitForIdle()
        assertTrue("Singles" in pinnedLabels)

        // 2. Pinned chip: trailing >=48dp unpin button + D-pad focus + Enter + Menu/SoftLeft.
        val pinnedChip0 = composeRule.onNodeWithTag("script_dialog_pinned_chip_0")
        val unpinButton0 = composeRule.onNodeWithTag("script_dialog_pinned_unpin_0")
        val _ = unpinButton0
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        val _ = pinnedChip0.requestFocus().assertIsFocused()
        val _ = pinnedChip0.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        val _ = unpinButton0.assertIsFocused()
        val _ = unpinButton0.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        assertTrue("Singles" !in pinnedLabels)

        // Menu on remaining pinned chip ("Cuddles", wire index 1) unpins it.
        val pinnedChip1 = composeRule.onNodeWithTag("script_dialog_pinned_chip_1")
        val _ = pinnedChip1.requestFocus().assertIsFocused()
        val _ = pinnedChip1.performKeyInput { pressKey(Key.SoftLeft) }
        composeRule.waitForIdle()
        assertTrue("Cuddles" !in pinnedLabels)

        // 3. Macro chip: trailing >=48dp delete button + D-pad focus + Enter + Menu/SoftLeft.
        val macroChip = composeRule.onNodeWithTag("script_dialog_macro_chip_0")
        val macroDeleteButton = composeRule.onNodeWithTag("script_dialog_macro_delete_0")
        val _ = macroDeleteButton
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        val _ = macroChip.requestFocus().assertIsFocused()
        val _ = macroChip.performKeyInput { pressKey(Key.Menu) }
        composeRule.waitForIdle()
        assertEquals(emptyList<String>(), deletedMacros)
        val _ = composeRule.onNodeWithTag("script_dialog_macro_delete_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("Book Read"), deletedMacros)

        val _ = macroChip.requestFocus().assertIsFocused()
        val _ = macroChip.performKeyInput { pressKey(Key.SoftLeft) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("script_dialog_macro_delete_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("Book Read", "Book Read"), deletedMacros)

        val _ = macroChip.requestFocus().assertIsFocused()
        val _ = macroChip.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        val _ = macroDeleteButton.assertIsFocused()
        val _ = macroDeleteButton.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("script_dialog_macro_delete_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("Book Read", "Book Read", "Book Read"), deletedMacros)

        // When disconnected, pin and delete buttons are disabled.
        isConnected = false
        composeRule.waitForIdle()
        val _ = gridPinButton.assertIsNotEnabled()
        val _ = macroDeleteButton.assertIsNotEnabled()
    }

    @Test
    fun scriptDebugConsoleMacroChipSupportsDpadRemoveButtonAndMenuSoftLeftShortcuts() {
        val macroA = LslChannelMacro(
            id = "m_reset",
            label = "Reset",
            channel = 42,
            payload = "reset",
            chatType = ChatType.NORMAL,
        )
        val macroB = LslChannelMacro(
            id = "m_ping",
            label = "Ping",
            channel = 42,
            payload = "ping",
            chatType = ChatType.NORMAL,
        )
        var macros by mutableStateOf(listOf(macroA, macroB))
        val removedIds = mutableListOf<String>()
        var canSendCommands by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScriptDebugConsoleSheet(
                    state = ScriptDebugState(),
                    selectedObjectId = null,
                    onSelectObjectTab = {},
                    canInspectObject = { false },
                    onInspectObject = {},
                    onMuteObject = { _, _ -> },
                    onClearObject = {},
                    onClearAll = {},
                    onCopyText = {},
                    mirrorToLocalChat = false,
                    onToggleMirrorToLocalChat = {},
                    clearOnClose = false,
                    onToggleClearOnClose = {},
                    onClose = {},
                    canSendCommands = canSendCommands,
                    macros = macros,
                    onRemoveMacro = { id ->
                        removedIds += id
                        macros = macros.filterNot { it.id == id }
                    },
                )
            }
        }
        composeRule.waitForIdle()

        val macroAChip = composeRule.onNodeWithTag("script_debug_macro_m_reset")
        val macroARemove = composeRule.onNodeWithTag("script_debug_macro_remove_m_reset")
        val _ = macroARemove
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        // D-pad focus traverses from macro chip to trailing remove button and Enter removes it with feedback.
        val _ = macroAChip.requestFocus().assertIsFocused()
        val _ = macroAChip.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        val _ = macroARemove.assertIsFocused()
        val _ = macroARemove.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        assertEquals(listOf("m_reset"), removedIds)
        val _ = composeRule.onNodeWithText("Macro deleted").assertIsDisplayed()

        // Menu / SoftLeft on remaining macro chip removes it.
        val macroBChip = composeRule.onNodeWithTag("script_debug_macro_m_ping")
        val _ = macroBChip.requestFocus().assertIsFocused()
        val _ = macroBChip.performKeyInput { pressKey(Key.Menu) }
        composeRule.waitForIdle()
        assertEquals(listOf("m_reset", "m_ping"), removedIds)

        // Re-add a macro and verify disabled state when canSendCommands = false.
        macros = listOf(macroB)
        canSendCommands = false
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("script_debug_macro_remove_m_ping").assertIsNotEnabled()
    }
}
