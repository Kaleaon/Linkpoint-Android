package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.Text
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
import androidx.compose.ui.test.assertIsFocused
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

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class KeypadLongClickAndControlsComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun audioCombinedClickableDispatchesMenuAndSoftLeftWithAudioAndRespectsGuards() {
        val playedSounds = mutableListOf<UiInteractionSound>()
        val parentReceivedKeys = mutableListOf<Key>()
        var longClicks = 0
        var optedOutLongClicks = 0
        var disabledLongClicks = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { playedSounds += it }) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(
                        modifier = Modifier.onKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown &&
                                (event.key == Key.Menu || event.key == Key.SoftLeft)
                            ) {
                                parentReceivedKeys += event.key
                                true
                            } else {
                                false
                            }
                        },
                    ) {
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .audioCombinedClickable(
                                    role = Role.Button,
                                    onClickLabel = "Primary",
                                    onLongClickLabel = "Secondary",
                                    longClickSound = UiInteractionSound.SELECTION_TICK,
                                    onClick = {},
                                    onLongClick = { longClicks++ },
                                )
                                .testTag("shortcut_enabled_target"),
                        ) {
                            Text("Enabled")
                        }
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .audioCombinedClickable(
                                    role = Role.Button,
                                    onClickLabel = "Primary",
                                    onLongClickLabel = "Secondary",
                                    keypadLongClickShortcutEnabled = false,
                                    onClick = {},
                                    onLongClick = { optedOutLongClicks++ },
                                )
                                .testTag("shortcut_opted_out_target"),
                        ) {
                            Text("OptedOut")
                        }
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .audioCombinedClickable(
                                    role = Role.Button,
                                    onClickLabel = "Primary",
                                    onClick = {},
                                    onLongClick = null,
                                )
                                .testTag("no_long_click_target"),
                        ) {
                            Text("NoLongClick")
                        }
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .audioCombinedClickable(
                                    role = Role.Button,
                                    enabled = false,
                                    onClickLabel = "Primary",
                                    onLongClickLabel = "Secondary",
                                    onClick = {},
                                    onLongClick = { disabledLongClicks++ },
                                )
                                .testTag("disabled_target"),
                        ) {
                            Text("Disabled")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Enabled target handles unmodified Key.Menu and Key.SoftLeft with audio and consumes them.
        val enabledNode = composeRule.onNodeWithTag("shortcut_enabled_target")
        val _ = enabledNode.requestFocus()
        composeRule.waitForIdle()
        val _ = enabledNode.assertIsFocused()

        val _ = enabledNode.performKeyInput { pressKey(Key.Menu) }
        val _ = enabledNode.performKeyInput { pressKey(Key.SoftLeft) }
        composeRule.waitForIdle()

        assertEquals(2, longClicks)
        assertEquals(
            listOf(UiInteractionSound.SELECTION_TICK, UiInteractionSound.SELECTION_TICK),
            playedSounds,
        )
        assertTrue("Parent must not receive consumed Menu/SoftLeft events", parentReceivedKeys.isEmpty())

        // Modified keys (Ctrl+Menu, Shift+SoftLeft) must not trigger onLongClick and must bubble.
        val _ = enabledNode.performKeyInput {
            withKeyDown(Key.CtrlLeft) { pressKey(Key.Menu) }
            withKeyDown(Key.ShiftLeft) { pressKey(Key.SoftLeft) }
        }
        composeRule.waitForIdle()
        assertEquals(2, longClicks)
        assertEquals(listOf(Key.Menu, Key.SoftLeft), parentReceivedKeys)

        // Opted-out target bubbles Key.Menu and Key.SoftLeft to parent.
        parentReceivedKeys.clear()
        val optedOutNode = composeRule.onNodeWithTag("shortcut_opted_out_target")
        val _ = optedOutNode.requestFocus()
        composeRule.waitForIdle()
        val _ = optedOutNode.performKeyInput {
            pressKey(Key.Menu)
            pressKey(Key.SoftLeft)
        }
        composeRule.waitForIdle()
        assertEquals(0, optedOutLongClicks)
        assertEquals(listOf(Key.Menu, Key.SoftLeft), parentReceivedKeys)

        // onLongClick = null target does not intercept Key.Menu or Key.SoftLeft.
        parentReceivedKeys.clear()
        val noLongClickNode = composeRule.onNodeWithTag("no_long_click_target")
        val _ = noLongClickNode.requestFocus()
        composeRule.waitForIdle()
        val _ = noLongClickNode.performKeyInput {
            pressKey(Key.Menu)
            pressKey(Key.SoftLeft)
        }
        composeRule.waitForIdle()
        assertEquals(listOf(Key.Menu, Key.SoftLeft), parentReceivedKeys)

        // Disabled target does not invoke onLongClick.
        assertEquals(0, disabledLongClicks)
    }

    @Test
    fun inventorySmartCollectionsStripExposesFocusableManageControlAndKeypadShortcutsForCustomOnly() {
        val starter = InventorySmartCollection(
            id = InventorySmartCollectionStore.STARTER_ID_DEMOS_TO_CLEAN,
            name = "Demos",
            isStarter = true,
        )
        val custom = InventorySmartCollection(
            id = "custom_outfits",
            name = "My Outfits",
            isStarter = false,
        )
        val toggled = mutableListOf<String>()
        val managed = mutableListOf<String>()
        val parentKeys = mutableListOf<Key>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier.onKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown &&
                            (event.key == Key.Menu || event.key == Key.SoftLeft)
                        ) {
                            parentKeys += event.key
                            true
                        } else {
                            false
                        }
                    },
                ) {
                    InventorySmartCollectionsStrip(
                        presets = listOf(starter, custom),
                        activePresetId = null,
                        enabled = true,
                        onTogglePreset = { toggled += it.id },
                        onManagePreset = { managed += it.id },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Starter collection remains read-only: no manage button, Menu/SoftLeft bubble to parent.
        composeRule.onNodeWithTag("inventory_smart_collection_manage_${starter.id}").assertDoesNotExist()
        val starterChip = composeRule.onNodeWithTag("inventory_smart_collection_chip_${starter.id}")
        val _ = starterChip.requestFocus()
        composeRule.waitForIdle()
        val _ = starterChip.performKeyInput {
            pressKey(Key.Menu)
            pressKey(Key.SoftLeft)
        }
        composeRule.waitForIdle()
        assertTrue(managed.isEmpty())
        assertEquals(listOf(Key.Menu, Key.SoftLeft), parentKeys)

        // Custom collection exposes a focusable >= 48.dp trailing manage button and keypad shortcuts.
        parentKeys.clear()
        val customChip = composeRule.onNodeWithTag("inventory_smart_collection_chip_${custom.id}")
        val customManageButton = composeRule.onNodeWithTag("inventory_smart_collection_manage_${custom.id}")
        val _ = customManageButton
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        // Focus custom chip -> Key.Menu and Key.SoftLeft invoke onManagePreset.
        val _ = customChip.requestFocus()
        composeRule.waitForIdle()
        val _ = customChip.assertIsFocused()
        val _ = customChip.performKeyInput {
            pressKey(Key.Menu)
            pressKey(Key.SoftLeft)
        }
        composeRule.waitForIdle()
        assertEquals(listOf("custom_outfits", "custom_outfits"), managed)
        assertTrue(parentKeys.isEmpty())

        // D-pad Right moves focus to trailing manage button; Enter activates onManagePreset.
        val _ = customChip.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        val _ = customManageButton.assertIsFocused()
        val _ = customManageButton.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        assertEquals(3, managed.size)

        // Direct click on chip still toggles preset.
        val _ = customChip.performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("custom_outfits"), toggled)
    }

    @Test
    fun scriptDialogButtonsMacrosAndPinnedChipsExposeFocusableControlsAndKeypadShortcuts() {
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
        var isConnected by mutableStateOf(true)
        var pinnedLabels by mutableStateOf(listOf("Singles"))
        val togglePinCalls = mutableListOf<String>()
        val deletedMacros = mutableListOf<String>()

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
                        togglePinCalls += label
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

        // Site 2: Dialog button exposes focusable >= 48.dp pin button + Menu/SoftLeft shortcuts.
        val cuddlesButton = composeRule.onNodeWithTag("script_dialog_button_1")
        val cuddlesPinButton = composeRule.onNodeWithTag("script_dialog_button_pin_1")
        val _ = cuddlesPinButton
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        val _ = cuddlesButton.requestFocus()
        composeRule.waitForIdle()
        val _ = cuddlesButton.assertIsFocused()
        val _ = cuddlesButton.performKeyInput { pressKey(Key.Menu) }
        composeRule.waitForIdle()
        assertEquals(listOf("Cuddles"), togglePinCalls)
        assertTrue("Cuddles" in pinnedLabels)

        val _ = cuddlesButton.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        val _ = cuddlesPinButton.assertIsFocused()
        val _ = cuddlesPinButton.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertEquals(listOf("Cuddles", "Cuddles"), togglePinCalls)
        assertTrue("Cuddles" !in pinnedLabels)

        val _ = cuddlesButton.requestFocus()
        composeRule.waitForIdle()
        val _ = cuddlesButton.performKeyInput { pressKey(Key.SoftLeft) }
        composeRule.waitForIdle()
        assertEquals(3, togglePinCalls.size)

        // Site 3: Macro chip exposes focusable >= 48.dp delete button + Menu/SoftLeft shortcuts.
        val macroChip = composeRule.onNodeWithTag("script_dialog_macro_chip_0")
        val macroDeleteButton = composeRule.onNodeWithTag("script_dialog_macro_delete_0")
        val _ = macroDeleteButton
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        val _ = macroChip.requestFocus()
        composeRule.waitForIdle()
        val _ = macroChip.assertIsFocused()
        val _ = macroChip.performKeyInput { pressKey(Key.Menu) }
        composeRule.waitForIdle()
        assertEquals(emptyList<String>(), deletedMacros)
        val _ = composeRule.onNodeWithTag("script_dialog_macro_delete_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("Book Read"), deletedMacros)

        val _ = macroChip.requestFocus()
        composeRule.waitForIdle()
        val _ = macroChip.performKeyInput { pressKey(Key.SoftLeft) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("script_dialog_macro_delete_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("Book Read", "Book Read"), deletedMacros)

        val _ = macroChip.requestFocus()
        composeRule.waitForIdle()
        val _ = macroChip.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        val _ = macroDeleteButton.assertIsFocused()
        val _ = macroDeleteButton.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("script_dialog_macro_delete_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(3, deletedMacros.size)

        // Site 4: Pinned chip exposes focusable >= 48.dp unpin button + Menu/SoftLeft shortcuts.
        togglePinCalls.clear()
        val pinnedChip = composeRule.onNodeWithTag("script_dialog_pinned_chip_0")
        val pinnedUnpinButton = composeRule.onNodeWithTag("script_dialog_pinned_unpin_0")
        val _ = pinnedUnpinButton
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        val _ = pinnedChip.requestFocus()
        composeRule.waitForIdle()
        val _ = pinnedChip.assertIsFocused()
        val _ = pinnedChip.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        val _ = pinnedUnpinButton.assertIsFocused()
        val _ = pinnedUnpinButton.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        assertEquals(listOf("Singles"), togglePinCalls)
        assertTrue("Singles" !in pinnedLabels)

        // Re-pin "Singles" and verify SoftLeft on pinned chip unpins it.
        val _ = composeRule.onNodeWithTag("script_dialog_button_pin_0").performClick()
        composeRule.waitForIdle()
        assertTrue("Singles" in pinnedLabels)

        val repinnedChip = composeRule.onNodeWithTag("script_dialog_pinned_chip_0")
        val _ = repinnedChip.requestFocus()
        composeRule.waitForIdle()
        val _ = repinnedChip.performKeyInput { pressKey(Key.SoftLeft) }
        composeRule.waitForIdle()
        assertTrue("Singles" !in pinnedLabels)

        // When disconnected, controls remain disabled and do not dispatch shortcuts.
        isConnected = false
        composeRule.waitForIdle()
        val priorDeletes = deletedMacros.size
        val _ = composeRule.onNodeWithTag("script_dialog_macro_delete_0").performClick()
        composeRule.waitForIdle()
        assertEquals(priorDeletes, deletedMacros.size)
    }

    @Test
    fun scriptDebugConsoleSavedMacroExposesFocusableRemoveButtonAndKeypadShortcuts() {
        val macro1 = LslChannelMacro(
            id = "m_reset",
            label = "Reset",
            channel = 42,
            payload = "reset",
            chatType = ChatType.NORMAL,
        )
        val macro2 = LslChannelMacro(
            id = "m_ping",
            label = "Ping",
            channel = 42,
            payload = "ping",
            chatType = ChatType.NORMAL,
        )
        val macro3 = LslChannelMacro(
            id = "m_status",
            label = "Status",
            channel = 42,
            payload = "status",
            chatType = ChatType.NORMAL,
        )
        var macros by mutableStateOf(listOf(macro1, macro2, macro3))
        var canSend by mutableStateOf(true)
        val removedIds = mutableListOf<String>()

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
                    canSendCommands = canSend,
                    macros = macros,
                    onSendCommand = { _, _, _ -> true },
                    onAddMacro = { _, _, _, _ -> },
                    onRemoveMacro = { id ->
                        removedIds += id
                        macros = macros.filterNot { it.id == id }
                    },
                )
            }
        }
        composeRule.waitForIdle()

        // Site 5: Macro chip exposes focusable >= 48.dp trailing remove button; D-pad Right + Enter removes it.
        val firstChip = composeRule.onNodeWithTag("script_debug_macro_m_reset")
        val firstRemoveButton = composeRule.onNodeWithTag("script_debug_macro_remove_m_reset")
        val _ = firstRemoveButton
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        val _ = firstChip.requestFocus()
        composeRule.waitForIdle()
        val _ = firstChip.assertIsFocused()
        val _ = firstChip.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        val _ = firstRemoveButton.assertIsFocused()
        val _ = firstRemoveButton.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()

        assertEquals(listOf("m_reset"), removedIds)
        val _ = composeRule.onNodeWithText("Macro deleted").assertIsDisplayed()

        // Key.Menu on second macro chip removes it.
        val secondChip = composeRule.onNodeWithTag("script_debug_macro_m_ping")
        val _ = secondChip.requestFocus()
        composeRule.waitForIdle()
        val _ = secondChip.performKeyInput { pressKey(Key.Menu) }
        composeRule.waitForIdle()
        assertEquals(listOf("m_reset", "m_ping"), removedIds)

        // When commands are disabled, remove button does not fire.
        canSend = false
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("script_debug_macro_remove_m_status").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("m_reset", "m_ping"), removedIds)

        // Re-enable commands and verify Key.SoftLeft removes the third macro chip.
        canSend = true
        composeRule.waitForIdle()
        val thirdChip = composeRule.onNodeWithTag("script_debug_macro_m_status")
        val _ = thirdChip.requestFocus()
        composeRule.waitForIdle()
        val _ = thirdChip.performKeyInput { pressKey(Key.SoftLeft) }
        composeRule.waitForIdle()
        assertEquals(listOf("m_reset", "m_ping", "m_status"), removedIds)
    }
}
