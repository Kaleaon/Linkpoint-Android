package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.TryOnComplexitySummary
import app.linkpoint.core.TryOnOutfitDiff
import app.linkpoint.core.TryOnOutfitSnapshot
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.tools.TeleportRallyState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.TryOnSessionState
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedExposedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.UiInteractionSound
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying one-shot [UiInteractionSound.DRAWER_CLOSE]
 * emission across all eight untitled [app.linkpoint.viewer.ui.components.ThemedBottomSheet]
 * custom header close buttons, [ThemedDropdownMenu], [ThemedExposedDropdownMenu], and the
 * [AdaptiveSplitCockpitPane] tools overflow popup.
 */
@RunWith(RobolectricTestRunner::class)
class ModalCloseAudioSheetsDropdownsPopupComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun tryOnDiffBottomSheetCloseButtonEmitsSingleDrawerCloseWithoutButtonTap() {
        val captured = mutableListOf<UiInteractionSound>()
        var sheetOpen by mutableStateOf(true)
        val snapshot = TryOnOutfitSnapshot(
            capturedAtMs = 1_000L,
            baseOutfitFolderId = null,
            cofTargetIds = emptySet(),
            wearableOrderDescriptions = emptyMap(),
            wearablesBySlot = emptyMap(),
            attachmentsByItemId = emptyMap(),
        )
        val state = TryOnSessionState(
            activeDemoName = "Demo Outfit",
            triedFolderIds = emptyList(),
            baseline = snapshot,
            diff = TryOnOutfitDiff(
                attachmentDiffs = emptyList(),
                wearableDiffs = emptyList(),
                complexity = TryOnComplexitySummary(
                    baselineArc = 10_000,
                    currentArc = 12_000,
                    deltaArc = 2_000,
                    percentDelta = 20,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    if (sheetOpen) {
                        TryOnDiffBottomSheet(
                            state = state,
                            onDismiss = { sheetOpen = false },
                            onRevert = {},
                            onKeep = {},
                            onToggleAttachment = {},
                            onToggleWearable = {},
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        val _ = composeRule.onNodeWithTag("try_on_diff_close_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertFalse(sheetOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE), captured)
        assertEquals(0, captured.count { it == UiInteractionSound.BUTTON_TAP })
    }

    @Test
    fun changeThumbnailSheetCloseButtonEmitsSingleDrawerCloseWithoutButtonTap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val captured = mutableListOf<UiInteractionSound>()
        var sheetOpen by mutableStateOf(true)
        val folder = InventoryFolder(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Evening Look",
            typeDefault = 47,
            version = 1,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    if (sheetOpen) {
                        ChangeThumbnailSheet(
                            host = app.host,
                            target = ChangeThumbnailTarget.OutfitFolder(folder),
                            onDismiss = { sheetOpen = false },
                            onStatusMessage = { _, _ -> },
                            aisSupportedOverride = false,
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        val _ = composeRule.onNodeWithTag("change_thumbnail_close").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertFalse(sheetOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE), captured)
        assertEquals(0, captured.count { it == UiInteractionSound.BUTTON_TAP })
    }

    @Test
    fun wardrobeLayerPickerSheetCloseButtonEmitsSingleDrawerCloseWithoutButtonTap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val captured = mutableListOf<UiInteractionSound>()
        var sheetOpen by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    if (sheetOpen) {
                        WardrobeLayerPickerSheet(
                            host = app.host,
                            initialSlot = null,
                            initialCategory = LayerManagerCategory.ALL,
                            wornWearableIds = emptySet(),
                            attachedIds = emptySet(),
                            onWearItem = { _, _ -> },
                            onDismiss = { sheetOpen = false },
                            filterDispatcher = Dispatchers.Unconfined,
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        val _ = composeRule.onNodeWithTag("bom_wardrobe_close").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertFalse(sheetOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE), captured)
        assertEquals(0, captured.count { it == UiInteractionSound.BUTTON_TAP })
    }

    @Test
    fun teleportRallyDetailSheetCloseButtonEmitsSingleDrawerCloseWithoutButtonTap() {
        val captured = mutableListOf<UiInteractionSound>()
        var sheetOpen by mutableStateOf(true)
        val rally = TeleportRallyState(
            id = UUID.randomUUID(),
            title = "Sandbox Rally",
            hostRegionName = "Sandbox Island",
            hostSlurl = "secondlife://Sandbox%20Island/128/128/25",
            inviteMessage = "Join us!",
            startedAtMs = 1_000L,
            lastActivityMs = 1_000L,
            members = emptyList(),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    if (sheetOpen) {
                        TeleportRallyDetailSheet(
                            rally = rally,
                            isConnected = false,
                            onResendPending = {},
                            onStartConference = {},
                            onDismissRally = {},
                            onCloseSheet = { sheetOpen = false },
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        val _ = composeRule.onNodeWithTag("teleport_rally_sheet_close_btn").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertFalse(sheetOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE), captured)
        assertEquals(0, captured.count { it == UiInteractionSound.BUTTON_TAP })
    }

    @Test
    fun inventoryAssetPickerSheetCloseButtonEmitsSingleDrawerCloseWithoutButtonTap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val captured = mutableListOf<UiInteractionSound>()
        var sheetOpen by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    if (sheetOpen) {
                        InventoryAssetPickerSheet(
                            host = app.host,
                            assetType = InventoryActionLogic.ASSET_TEXTURE,
                            title = "Select Texture",
                            onSelect = { _, _ -> },
                            onDismiss = { sheetOpen = false },
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        val _ = composeRule.onNodeWithTag("inventory_picker_close").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertFalse(sheetOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE), captured)
        assertEquals(0, captured.count { it == UiInteractionSound.BUTTON_TAP })
    }

    @Test
    fun linkManagerItemPickerSheetCloseButtonEmitsSingleDrawerCloseWithoutButtonTap() {
        val captured = mutableListOf<UiInteractionSound>()
        var sheetOpen by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    if (sheetOpen) {
                        LinkManagerItemPickerSheet(
                            inv = InventoryState(),
                            title = "Pick Target Item",
                            allowLinks = false,
                            excludeItemId = null,
                            scanDispatcher = Dispatchers.Unconfined,
                            onSelect = {},
                            onDismiss = { sheetOpen = false },
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        val _ = composeRule.onNodeWithTag("link_manager_picker_close").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertFalse(sheetOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE), captured)
        assertEquals(0, captured.count { it == UiInteractionSound.BUTTON_TAP })
    }

    @Test
    fun languagePickerSheetCloseButtonEmitsSingleDrawerCloseWithoutButtonTap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val captured = mutableListOf<UiInteractionSound>()
        var sheetOpen by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    if (sheetOpen) {
                        LanguagePickerSheet(
                            host = app.host,
                            onDismiss = { sheetOpen = false },
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        val _ = composeRule.onNodeWithTag("language_sheet_close").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertFalse(sheetOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE), captured)
        assertEquals(0, captured.count { it == UiInteractionSound.BUTTON_TAP })
    }

    @Test
    fun protectedFoldersSheetCloseButtonEmitsSingleDrawerCloseWithoutButtonTap() {
        val captured = mutableListOf<UiInteractionSound>()
        var sheetOpen by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    if (sheetOpen) {
                        ProtectedFoldersSheet(
                            inv = InventoryState(),
                            onOpenFolder = {},
                            onUnprotectFolder = {},
                            onDismiss = { sheetOpen = false },
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        val _ = composeRule.onNodeWithTag("protected_folders_close").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertFalse(sheetOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE), captured)
        assertEquals(0, captured.count { it == UiInteractionSound.BUTTON_TAP })
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun themedDropdownMenuEmitsDrawerCloseOnceOnEscapeAndBackButNotOnItemSelect() {
        val captured = mutableListOf<UiInteractionSound>()
        var expanded by mutableStateOf(false)
        var selectedItem by mutableStateOf<String?>(null)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                        Box {
                            ThemedButton(
                                onClick = { expanded = true },
                                modifier = Modifier.testTag("dropdown_audio_trigger"),
                                playInteractionSound = false,
                            ) {
                                Text("Open")
                            }
                            ThemedDropdownMenu(
                                expanded = expanded,
                                onDismissRequest = { expanded = false },
                                modifier = Modifier.testTag("dropdown_audio_menu"),
                            ) {
                                ThemedDropdownMenuItem(
                                    text = { Text("First") },
                                    onClick = {
                                        selectedItem = "first"
                                        expanded = false
                                    },
                                    modifier = Modifier.testTag("dropdown_audio_item_first"),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Case 1: Selecting an item plays its selection cue and does NOT emit DRAWER_CLOSE.
        val _ = composeRule.onNodeWithTag("dropdown_audio_trigger").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("dropdown_audio_item_first").performClick()
        composeRule.waitForIdle()
        assertEquals("first", selectedItem)
        assertFalse(expanded)
        assertEquals(0, captured.count { it == UiInteractionSound.DRAWER_CLOSE })
        assertTrue(captured.contains(UiInteractionSound.BUTTON_TAP))

        // Case 2: Dismissing via Escape emits DRAWER_CLOSE once.
        captured.clear()
        val _ = composeRule.onNodeWithTag("dropdown_audio_trigger").performClick()
        composeRule.waitForIdle()
        val itemNodeForEsc = composeRule.onNodeWithTag("dropdown_audio_item_first")
        val _ = itemNodeForEsc.requestFocus()
        composeRule.waitForIdle()
        val _ = itemNodeForEsc.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertFalse(expanded)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), captured)

        // Case 3: Re-opening and dismissing via Back emits DRAWER_CLOSE once (one-shot resets).
        captured.clear()
        val _ = composeRule.onNodeWithTag("dropdown_audio_trigger").performClick()
        composeRule.waitForIdle()
        val itemNodeForBack = composeRule.onNodeWithTag("dropdown_audio_item_first")
        val _ = itemNodeForBack.requestFocus()
        composeRule.waitForIdle()
        val _ = itemNodeForBack.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertFalse(expanded)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), captured)
    }

    @OptIn(ExperimentalMaterial3Api::class, ExperimentalTestApi::class)
    @Test
    fun themedExposedDropdownMenuEmitsDrawerCloseOnceOnEscapeAndBackButNotOnItemSelect() {
        val captured = mutableListOf<UiInteractionSound>()
        var expanded by mutableStateOf(false)
        var selected by mutableStateOf("Alpha")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                        ExposedDropdownMenuBox(
                            expanded = expanded,
                            onExpandedChange = { expanded = it },
                        ) {
                            ThemedTextField(
                                value = selected,
                                onValueChange = {},
                                readOnly = true,
                                modifier = Modifier
                                    .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                    .fillMaxWidth()
                                    .testTag("exposed_dropdown_audio_field"),
                            )
                            ThemedExposedDropdownMenu(
                                expanded = expanded,
                                onDismissRequest = { expanded = false },
                                modifier = Modifier.testTag("exposed_dropdown_audio_menu"),
                            ) {
                                ThemedDropdownMenuItem(
                                    text = { Text("Beta") },
                                    onClick = {
                                        selected = "Beta"
                                        expanded = false
                                    },
                                    modifier = Modifier.testTag("exposed_dropdown_audio_item_beta"),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Case 1: Selecting an item closes without emitting DRAWER_CLOSE.
        expanded = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("exposed_dropdown_audio_item_beta").performClick()
        composeRule.waitForIdle()
        assertEquals("Beta", selected)
        assertFalse(expanded)
        assertEquals(0, captured.count { it == UiInteractionSound.DRAWER_CLOSE })

        // Case 2: Dismissing via Escape emits DRAWER_CLOSE once.
        captured.clear()
        expanded = true
        composeRule.waitForIdle()
        val itemForEsc = composeRule.onNodeWithTag("exposed_dropdown_audio_item_beta")
        val _ = itemForEsc.requestFocus()
        composeRule.waitForIdle()
        val _ = itemForEsc.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertFalse(expanded)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), captured)

        // Case 3: Re-opening and dismissing via Back emits DRAWER_CLOSE once.
        captured.clear()
        expanded = true
        composeRule.waitForIdle()
        val itemForBack = composeRule.onNodeWithTag("exposed_dropdown_audio_item_beta")
        val _ = itemForBack.requestFocus()
        composeRule.waitForIdle()
        val _ = itemForBack.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertFalse(expanded)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), captured)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun splitCockpitToolsPopupEmitsDrawerCloseOnceOnEscapeAndBackButNotOnToolSelection() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val captured = mutableListOf<UiInteractionSound>()
        var selectedPane by mutableStateOf(SplitCockpitPane.PARCEL)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    Box(Modifier.fillMaxSize()) {
                        AdaptiveSplitCockpitPane(
                            host = app.host,
                            selected = selectedPane,
                            onSelect = { selectedPane = it },
                            onCollapse = {},
                        )
                    }
                }
            }
        }

        // Case 1: Selecting a tool row emits TAB_SWITCH and zero DRAWER_CLOSE.
        val _ = composeRule.onNodeWithTag("split_cockpit_tools_menu_trigger").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("split_cockpit_tools_menu").assertIsDisplayed()
        captured.clear()

        val _ = composeRule.onNodeWithTag("split_pane_tab_sound").performClick()
        composeRule.waitForIdle()
        assertEquals(SplitCockpitPane.SOUND, selectedPane)
        composeRule.onNodeWithTag("split_cockpit_tools_menu").assertDoesNotExist()
        assertEquals(listOf(UiInteractionSound.TAB_SWITCH), captured)
        assertEquals(0, captured.count { it == UiInteractionSound.DRAWER_CLOSE })

        // Case 2: Dismissing via Escape emits DRAWER_CLOSE once.
        val _ = composeRule.onNodeWithTag("split_cockpit_tools_menu_trigger").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("split_cockpit_tools_menu").assertIsDisplayed()
        captured.clear()

        val soundRowForEsc = composeRule.onNodeWithTag("split_pane_tab_sound")
        val _ = soundRowForEsc.requestFocus()
        composeRule.waitForIdle()
        val _ = soundRowForEsc.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("split_cockpit_tools_menu").assertDoesNotExist()
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), captured)

        // Case 3: Re-opening and dismissing via Back emits DRAWER_CLOSE once.
        val _ = composeRule.onNodeWithTag("split_cockpit_tools_menu_trigger").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("split_cockpit_tools_menu").assertIsDisplayed()
        captured.clear()

        val voiceRowForBack = composeRule.onNodeWithTag("split_pane_tab_voice")
        val _ = voiceRowForBack.requestFocus()
        composeRule.waitForIdle()
        val _ = voiceRowForBack.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("split_cockpit_tools_menu").assertDoesNotExist()
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), captured)
    }
}
