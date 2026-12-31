package app.linkpoint.viewer.ui

import app.linkpoint.feature.buildstudio.R as BuildStudioR
import app.linkpoint.feature.settings.R as SettingsR
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.OfflineOutfitEntry
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.ThemedModalDialog
import app.linkpoint.viewer.ui.components.UiInteractionSound
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class GuardedModalDismissalAudioComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun advanceManualFrames(count: Int = 3) {
        Snapshot.sendApplyNotifications()
        for (i in 0 until count) {
            composeRule.mainClock.advanceTimeByFrame()
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun appearanceBottomSheetCleanDismissalEmitsSingleDrawerCloseViaHeaderAndEscape() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetCustomTheme()
        val captured = mutableListOf<UiInteractionSound>()
        var sheetOpen by mutableStateOf(false)

        composeRule.setContent {
            val paletteKey by host.palette.collectAsStateWithLifecycle()
            val layoutKey by host.layout.collectAsStateWithLifecycle()
            val customTheme by host.customTheme.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(layoutKey),
                customTheme = customTheme,
            ) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    if (sheetOpen) {
                        AppearanceBottomSheet(
                            host = host,
                            onDismiss = { sheetOpen = false },
                        )
                    }
                }
            }
        }

        // Clean dismissal via custom header close button: 1 DRAWER_CLOSE, 0 BUTTON_TAP.
        sheetOpen = true
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        captured.clear()
        val _ = composeRule.onNodeWithTag("appearance_sheet_close")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertFalse(sheetOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), captured)

        // Clean dismissal via Escape key: 1 DRAWER_CLOSE, 0 BUTTON_TAP.
        captured.clear()
        sheetOpen = true
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        captured.clear()
        val _ = composeRule.onNodeWithTag("appearance_sheet_close").performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertFalse(sheetOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), captured)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun appearanceBottomSheetDirtyDismissalBlocksCloseAudioAndDiscardSaveAvoidButtonTapCollision() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetCustomTheme()
        val captured = mutableListOf<UiInteractionSound>()
        var sheetOpen by mutableStateOf(false)

        composeRule.setContent {
            val paletteKey by host.palette.collectAsStateWithLifecycle()
            val layoutKey by host.layout.collectAsStateWithLifecycle()
            val customTheme by host.customTheme.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(layoutKey),
                customTheme = customTheme,
            ) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    if (sheetOpen) {
                        AppearanceBottomSheet(
                            host = host,
                            onDismiss = { sheetOpen = false },
                        )
                    }
                }
            }
        }

        fun dirtyDraftViaNameInput() {
            composeRule.onNodeWithTag("theme_studio_name_input").performTextClearance()
            composeRule.onNodeWithTag("theme_studio_name_input").performTextInput("Unsaved Draft")
            composeRule.waitForIdle()
        }

        // Case 1: Dirty blocked close on Escape emits 0 DRAWER_CLOSE and opens unsaved dialog; Discard emits only DRAWER_CLOSE.
        sheetOpen = true
        composeRule.waitForIdle()
        dirtyDraftViaNameInput()

        captured.clear()
        val _ = composeRule.onNodeWithTag("appearance_sheet_close").performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertTrue(sheetOpen)
        val _ = composeRule.onNodeWithTag("theme_studio_unsaved_discard").assertIsDisplayed()
        assertEquals(0, captured.count { it == UiInteractionSound.DRAWER_CLOSE })
        assertEquals(1, captured.count { it == UiInteractionSound.DRAWER_OPEN })

        captured.clear()
        val _ = composeRule.onNodeWithTag("theme_studio_unsaved_discard")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertFalse(sheetOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), captured)
        assertEquals(0, captured.count { it == UiInteractionSound.BUTTON_TAP })

        // Case 2: Dirty blocked close on header button emits 0 DRAWER_CLOSE; Save emits only DRAWER_CLOSE (0 BUTTON_TAP).
        host.resetCustomTheme()
        sheetOpen = true
        composeRule.waitForIdle()
        dirtyDraftViaNameInput()

        captured.clear()
        val _ = composeRule.onNodeWithTag("appearance_sheet_close")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertTrue(sheetOpen)
        val _ = composeRule.onNodeWithTag("theme_studio_unsaved_save").assertIsDisplayed()
        assertEquals(0, captured.count { it == UiInteractionSound.DRAWER_CLOSE })
        assertEquals(1, captured.count { it == UiInteractionSound.DRAWER_OPEN })

        captured.clear()
        val _ = composeRule.onNodeWithTag("theme_studio_unsaved_save")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertFalse(sheetOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), captured)
        assertEquals(0, captured.count { it == UiInteractionSound.BUTTON_TAP })
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun inventoryPropertiesSheetBlocksAudioWhileSavingOrDirtyAndPlaysOnceWhenClean() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val captured = mutableListOf<UiInteractionSound>()
        var sheetOpen by mutableStateOf(true)
        var saving by mutableStateOf(true)
        val rootFolderId = UUID.randomUUID()
        val item = InventoryItem(
            id = UUID.randomUUID(),
            parentId = rootFolderId,
            name = "Test Widget",
            assetType = 6,
            invType = 6,
            description = "Original",
            assetId = UUID.randomUUID(),
        )
        val inv = InventoryState(rootId = rootFolderId)

        // Manual clock avoids Espresso idling timeout while CircularProgressIndicator animates during saving = true.
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    if (sheetOpen) {
                        InventoryPropertiesSheet(
                            item = item,
                            inv = inv,
                            host = host,
                            saving = saving,
                            onDismiss = { sheetOpen = false },
                            onSave = {},
                        )
                    }
                }
            }
        }
        advanceManualFrames()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        // 1. Blocked while saving: Escape emits zero DRAWER_CLOSE and stays open.
        captured.clear()
        val _ = composeRule.onNodeWithTag("inventory_properties_description_input")
            .performKeyInput { pressKey(Key.Escape) }
        advanceManualFrames()
        assertTrue(sheetOpen)
        assertEquals(emptyList<UiInteractionSound>(), captured)

        // 2. Dirty while not saving: Escape opens discard dialog with zero DRAWER_CLOSE.
        saving = false
        advanceManualFrames()
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_properties_description_input").performTextReplacement("Modified")
        composeRule.waitForIdle()

        captured.clear()
        val _ = composeRule.onNodeWithTag("inventory_properties_description_input")
            .performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertTrue(sheetOpen)
        val _ = composeRule.onNodeWithTag("inventory_properties_discard_cancel").assertIsDisplayed()
        assertEquals(0, captured.count { it == UiInteractionSound.DRAWER_CLOSE })
        assertEquals(1, captured.count { it == UiInteractionSound.DRAWER_OPEN })

        // Dismiss discard dialog, revert description to clean, then close via Escape -> 1 DRAWER_CLOSE.
        val _ = composeRule.onNodeWithTag("inventory_properties_discard_cancel")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_properties_description_input").performTextReplacement("Original")
        composeRule.waitForIdle()

        captured.clear()
        val _ = composeRule.onNodeWithTag("inventory_properties_description_input")
            .performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertFalse(sheetOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), captured)
    }

    @Test
    fun gestureEditorDialogBlockedDirtyCloseDoesNotEmitOrLatchDrawerClose() {
        val captured = mutableListOf<UiInteractionSound>()
        var dialogOpen by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    if (dialogOpen) {
                        GestureEditorDialogContent(
                            mode = GestureEditMode.Create(folderId = UUID.randomUUID()),
                            inventoryItems = emptyList(),
                            onPreview = { _, _ -> },
                            onSave = { _, _, _, _ -> },
                            onDismiss = { dialogOpen = false },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        // Make gesture dirty by entering a trigger.
        composeRule.onNodeWithTag("gesture_editor_trigger_input").performTextInput("/wave")
        composeRule.waitForIdle()

        captured.clear()
        val _ = composeRule.onNodeWithContentDescription("Close New Gesture").performClick()
        composeRule.waitForIdle()
        assertTrue(dialogOpen)
        assertEquals(0, captured.count { it == UiInteractionSound.DRAWER_CLOSE })
        assertEquals(1, captured.count { it == UiInteractionSound.DRAWER_OPEN })

        // Keep editing, clear trigger back to clean, then close -> 1 DRAWER_CLOSE.
        val _ = composeRule.onNodeWithTag("gesture_discard_cancel").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("gesture_editor_trigger_input").performTextReplacement("")
        composeRule.waitForIdle()

        captured.clear()
        val _ = composeRule.onNodeWithContentDescription("Close New Gesture").performClick()
        composeRule.waitForIdle()
        assertFalse(dialogOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), captured)
    }

    @Test
    fun notecardEditorDialogBlockedDirtyCloseDoesNotEmitOrLatchDrawerClose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val captured = mutableListOf<UiInteractionSound>()
        var dialogOpen by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    if (dialogOpen) {
                        NotecardEditorDialog(
                            host = host,
                            mode = NotecardEditMode.Create(folderId = UUID.randomUUID()),
                            onSaved = {},
                            onDismiss = { dialogOpen = false },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        // Make notecard dirty by typing body text.
        composeRule.onNodeWithTag("notecard_editor_body_input").performTextInput("Draft line")
        composeRule.waitForIdle()

        captured.clear()
        val _ = composeRule.onNodeWithContentDescription("Close New Notecard").performClick()
        composeRule.waitForIdle()
        assertTrue(dialogOpen)
        assertEquals(0, captured.count { it == UiInteractionSound.DRAWER_CLOSE })
        assertEquals(1, captured.count { it == UiInteractionSound.DRAWER_OPEN })

        // Keep editing, revert body to clean, then close -> 1 DRAWER_CLOSE.
        val _ = composeRule.onNodeWithTag("notecard_discard_cancel").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("notecard_editor_body_input").performTextReplacement("")
        composeRule.waitForIdle()

        captured.clear()
        val _ = composeRule.onNodeWithContentDescription("Close New Notecard").performClick()
        composeRule.waitForIdle()
        assertFalse(dialogOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), captured)
    }

    @Test
    fun addCustomGridDialogCancelsProbeAndPlaysCloseAudioOnceWhenClosedWhileProbing() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val title = app.getString(SettingsR.string.shell_login_add_custom_grid_2)
        val captured = mutableListOf<UiInteractionSound>()
        var dialogOpen by mutableStateOf(true)
        var probeCancelled = false
        val probeGate = CompletableDeferred<Unit>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    if (dialogOpen) {
                        AddCustomGridDialog(
                            initialUri = "https://grid.example.test:8002/",
                            onDismiss = { dialogOpen = false },
                            onAddGrid = { _, _ ->
                                try {
                                    probeGate.await()
                                } catch (e: CancellationException) {
                                    probeCancelled = true
                                    throw e
                                }
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        // Switch to manual clock before starting probe so CrystalLoader does not block idling.
        composeRule.mainClock.autoAdvance = false
        try {
            val _ = composeRule.onNodeWithTag("custom_grid_confirm").performClick()
            advanceManualFrames()

            // Closing while probing cancels the active probe, closes the dialog, and emits DRAWER_CLOSE once.
            captured.clear()
            val _ = composeRule.onNodeWithContentDescription("Close $title")
                .performSemanticsAction(SemanticsActions.OnClick)
            advanceManualFrames()
            assertTrue(probeCancelled)
            assertFalse(dialogOpen)
            assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), captured)
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun offlineDressingRoomSheetCloseButtonEmitsOnlyDrawerClose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val captured = mutableListOf<UiInteractionSound>()
        var sheetOpen by mutableStateOf(true)
        val account = OfflineHubAccountOption(
            gridKey = "secondlife",
            gridLabel = "Second Life",
            residentName = "Test Resident",
            canonicalScope = "secondlife::test_resident",
            legacyAccountKey = "test_resident",
        )
        val entry = OfflineOutfitEntry(
            folderId = UUID.randomUUID(),
            name = "Evening Jacket",
            itemCount = 4,
            isPinned = false,
            hasThumbnail = false,
            hasAppearanceSnapshot = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    if (sheetOpen) {
                        OfflineDressingRoomSheet(
                            host = host,
                            account = account,
                            entry = entry,
                            fallbackTitle = "Outfit",
                            isQueuedForNextLogin = false,
                            onQueueForNextLogin = {},
                            onThumbnailSaved = {},
                            onDismiss = { sheetOpen = false },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        captured.clear()
        val _ = composeRule.onNodeWithTag("offline_dressing_room_close")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertFalse(sheetOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), captured)
    }

    @Test
    fun autoReplaceSettingsBackButtonSuppressesButtonTapInModalAndKeepsItStandalone() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val captured = mutableListOf<UiInteractionSound>()
        var modalOpen by mutableStateOf(true)
        var standaloneBackCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    if (modalOpen) {
                        ThemedModalDialog(
                            onDismissRequest = { modalOpen = false },
                            paneTitle = "Auto-Replace Settings",
                        ) { dismiss ->
                            AutoReplaceSettingsScreen(
                                host = host,
                                onBack = dismiss,
                            )
                        }
                    } else {
                        AutoReplaceSettingsScreen(
                            host = host,
                            onBack = { standaloneBackCount++ },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        // Modal-hosted back button emits only DRAWER_CLOSE (no BUTTON_TAP).
        captured.clear()
        val _ = composeRule.onNodeWithTag("auto_replace_back_button")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertFalse(modalOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), captured)

        // Standalone-hosted back button emits BUTTON_TAP.
        captured.clear()
        val _ = composeRule.onNodeWithTag("auto_replace_back_button")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(1, standaloneBackCount)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), captured)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun cameraTextureCaptureDialogBlockedBusyDismissalDoesNotEmitOrLatchDrawerClose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val title = app.getString(BuildStudioR.string.upload_camera_dialog_title)
        val captured = mutableListOf<UiInteractionSound>()
        var dialogOpen by mutableStateOf(true)
        var isConfirmBusy by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    if (dialogOpen) {
                        CameraTextureCaptureDialog(
                            onCaptured = { _, _ -> },
                            onDismiss = { dialogOpen = false },
                            isConfirmBusy = isConfirmBusy,
                            cameraSessionBinder = { _, _, _, _, _, _, _ -> {} },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        // Blocked dismissal while busy must stay silent and keep the dialog open.
        captured.clear()
        val _ = composeRule.onNodeWithContentDescription("Close $title")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertTrue(dialogOpen)
        assertEquals(emptyList<UiInteractionSound>(), captured)

        // Once no longer busy, real dismissal emits DRAWER_CLOSE once (not latched).
        isConfirmBusy = false
        composeRule.waitForIdle()

        captured.clear()
        val _ = composeRule.onNodeWithContentDescription("Close $title")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertFalse(dialogOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), captured)
    }

    @Test
    fun localTexturePickerSheetBlockedImportDismissalStaysSilentAndIdleDismissalEmitsDrawerClose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val title = app.getString(R.string.world_build_studio_local_texture_title)
        val captured = mutableListOf<UiInteractionSound>()
        var showBusySheet by mutableStateOf(true)
        var showIdleSheet by mutableStateOf(false)

        // Manual clock avoids Espresso idling timeout while the importing progress indicator animates.
        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                        if (showBusySheet) {
                            LocalTexturePickerSheet(
                                host = host,
                                onApplyLocalTexture = { true },
                                onPromoteToUpload = {},
                                onDismiss = { showBusySheet = false },
                                initialImporting = true,
                            )
                        }
                        if (showIdleSheet) {
                            LocalTexturePickerSheet(
                                host = host,
                                onApplyLocalTexture = { true },
                                onPromoteToUpload = {},
                                onDismiss = { showIdleSheet = false },
                                initialImporting = false,
                            )
                        }
                    }
                }
            }
            advanceManualFrames()
            assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

            // Blocked dismissal while importing emits zero cues and stays open.
            captured.clear()
            val _ = composeRule.onNodeWithContentDescription("Close $title")
                .performSemanticsAction(SemanticsActions.OnClick)
            advanceManualFrames()
            assertTrue(showBusySheet)
            assertEquals(emptyList<UiInteractionSound>(), captured)

            // Idle sheet dismissal emits DRAWER_CLOSE once.
            showBusySheet = false
            showIdleSheet = true
            advanceManualFrames()

            captured.clear()
            val _ = composeRule.onNodeWithContentDescription("Close $title")
                .performSemanticsAction(SemanticsActions.OnClick)
            advanceManualFrames()
            assertFalse(showIdleSheet)
            assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), captured)
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun notificationCenterFilterTabsEmitTabSwitchOnlyWhenChangingTab() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val captured = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    NotificationCenterDrawer(
                        host = host,
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Ensure ALL filter is active before asserting re-tap silence and tab-switch cues.
        val _ = composeRule.onNodeWithTag("notification_filter_all")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        captured.clear()

        // Re-tapping active ALL tab stays silent.
        val _ = composeRule.onNodeWithTag("notification_filter_all")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(emptyList<UiInteractionSound>(), captured)

        // Switching to ACTIONABLE emits TAB_SWITCH.
        val _ = composeRule.onNodeWithTag("notification_filter_actionable")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TAB_SWITCH), captured)

        // Re-tapping ACTIONABLE stays silent.
        val _ = composeRule.onNodeWithTag("notification_filter_actionable")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TAB_SWITCH), captured)
    }
}
