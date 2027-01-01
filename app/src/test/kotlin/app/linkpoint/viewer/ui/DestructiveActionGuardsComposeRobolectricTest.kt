package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.model.ScriptDialogMacroStep
import app.linkpoint.core.model.ScriptDialogMacroStepKind
import app.linkpoint.viewer.ParcelVenueLocation
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.chatTextColors
import app.linkpoint.viewer.data.ChatColorSource
import app.linkpoint.viewer.data.ChatDisplayPrefs
import app.linkpoint.viewer.data.GroupNoticeTemplate
import app.linkpoint.viewer.data.MerchantReplyTemplate
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.ScriptDialogMacro
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.setChatTextColor
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.world.GraphicsPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Interactive Compose UI tests covering all eight newly guarded destructive surfaces:
 * - Five irreversible deletions gated behind `ConfirmDestructiveDialog` (dismiss preserves state;
 *   confirm mutates state; buttons meet >= 48dp touch height).
 * - Three reversible local resets guarded by pre-reset snapshots + `showUndoSnackbar` (tapping Undo
 *   restores the exact prior configuration).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-port")
class DestructiveActionGuardsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun merchantReplyTemplateDeleteRequiresConfirmationAndDismissPreservesState() {
        val template = MerchantReplyTemplate(
            id = "tpl_redeliver",
            label = "Redelivered",
            body = "Hi {buyer}, I redelivered {item}!",
        )
        var templates by mutableStateOf(listOf(template))
        val deletedIds = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                MerchantReplyTemplateManagerSheet(
                    templates = templates,
                    onSaveTemplate = { _, _, _ -> },
                    onDeleteTemplate = { id ->
                        deletedIds += id
                        templates = templates.filterNot { it.id == id }
                    },
                    onMoveTemplate = { _, _ -> },
                    onDismiss = {},
                )
            }
        }

        // First tap opens ConfirmDestructiveDialog without deleting.
        val _ = composeRule.onNodeWithTag("im_merchant_template_delete_tpl_redeliver").performClick()
        composeRule.waitForIdle()
        assertTrue(deletedIds.isEmpty())
        assertEquals(1, templates.size)

        // Dismiss preserves template intact.
        val _ = composeRule.onNodeWithTag("im_merchant_template_delete_dismiss")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertTrue(deletedIds.isEmpty())
        assertEquals(1, templates.size)

        // Confirm deletes template.
        val _ = composeRule.onNodeWithTag("im_merchant_template_delete_tpl_redeliver").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("im_merchant_template_delete_confirm")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("tpl_redeliver"), deletedIds)
        assertTrue(templates.isEmpty())
    }

    @Test
    fun groupNoticeTemplateDeleteRequiresConfirmationAndDismissPreservesState() {
        val template = GroupNoticeTemplate(
            id = "gn_weekly",
            groupId = "group-weekly",
            name = "Weekly Event",
            subject = "Tonight's Show",
            body = "Join us at 6 PM SLT!",
            attachmentItemId = null,
            attachmentName = null,
            createdAtMs = 1_000L,
        )
        var templates by mutableStateOf(listOf(template))
        val deletedIds = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PostGroupNoticeDialogContent(
                    inv = InventoryState(),
                    onSendNotice = { _, _, _ -> Result.success(Unit) },
                    onDismiss = {},
                    attachmentPickerSheet = { _, _ -> },
                    templates = templates,
                    onSaveTemplate = { _, _, _, _, _ -> },
                    onDeleteTemplate = { id ->
                        deletedIds += id
                        templates = templates.filterNot { it.id == id }
                    },
                )
            }
        }

        // Open templates menu and tap delete item -> opens confirmation dialog.
        val _ = composeRule.onNodeWithTag("group_post_notice_templates_btn").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_notice_template_delete_gn_weekly").performClick()
        composeRule.waitForIdle()
        assertTrue(deletedIds.isEmpty())

        // Dismiss preserves template.
        val _ = composeRule.onNodeWithTag("group_notice_template_delete_dismiss")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertTrue(deletedIds.isEmpty())
        assertEquals(1, templates.size)

        // Confirm deletes template.
        val _ = composeRule.onNodeWithTag("group_post_notice_templates_btn").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_notice_template_delete_gn_weekly").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_notice_template_delete_confirm")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("gn_weekly"), deletedIds)
        assertTrue(templates.isEmpty())
    }

    @Test
    fun scriptDialogMacroDeleteRequiresConfirmationForLongPressAndCloseIcon() {
        val objectId = UUID.randomUUID()
        val dialog = ScriptDialog(
            objectId = objectId,
            objectName = "Dance HUD",
            ownerName = "Maya Linden",
            message = "Pick a dance:",
            channel = -100,
            imageId = UUID(0, 0),
            buttons = listOf("Salsa", "Waltz"),
        )
        val macro = ScriptDialogMacro(
            id = UUID.randomUUID(),
            name = "Quick Salsa",
            objectId = objectId,
            objectName = dialog.objectName,
            ownerId = dialog.ownerId,
            steps = listOf(ScriptDialogMacroStep(ScriptDialogMacroStepKind.BUTTON, "Salsa")),
            updatedAtEpochMs = 1_000L,
        )
        var macros by mutableStateOf(listOf(macro))
        val deletedNames = mutableListOf<String>()
        val worldInput = WorldInputController()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScriptDialogInteractionContent(
                    dialog = dialog,
                    worldInput = worldInput,
                    isConnected = true,
                    onSelectButton = {},
                    onSubmitText = { false },
                    macros = macros,
                    onRunMacro = {},
                    onDeleteMacro = { target ->
                        deletedNames += target.name
                        macros = macros.filterNot { it.id == target.id }
                    },
                )
            }
        }

        // Long-press opens confirmation dialog; dismiss preserves macro.
        val _ = composeRule.onNodeWithTag("script_dialog_macro_chip_0").performTouchInput { longClick() }
        composeRule.waitForIdle()
        assertTrue(deletedNames.isEmpty())
        val _ = composeRule.onNodeWithTag("script_dialog_macro_delete_dismiss")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertTrue(deletedNames.isEmpty())
        assertEquals(1, macros.size)

        // Close icon opens confirmation dialog; confirm deletes macro.
        val _ = composeRule.onNodeWithTag("script_dialog_macro_delete_0").performClick()
        composeRule.waitForIdle()
        assertTrue(deletedNames.isEmpty())
        val _ = composeRule.onNodeWithTag("script_dialog_macro_delete_confirm")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("Quick Salsa"), deletedNames)
        assertTrue(macros.isEmpty())
    }

    @Test
    fun offlineLanguagePackDeleteRequiresConfirmationAndDismissPreservesPack() {
        var downloaded by mutableStateOf(setOf("ja"))
        val deletedCodes = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineLanguagePacksSheet(
                    downloadedModels = downloaded,
                    packStates = emptyMap(),
                    onDownload = {},
                    onDelete = { code ->
                        deletedCodes += code
                        downloaded = downloaded - code
                    },
                    onDismiss = {},
                )
            }
        }

        // First tap opens ConfirmDestructiveDialog without deleting.
        val _ = composeRule.onNodeWithTag("offline_pack_delete_ja").performClick()
        composeRule.waitForIdle()
        assertTrue(deletedCodes.isEmpty())
        assertTrue("ja" in downloaded)

        // Dismiss keeps pack installed.
        val _ = composeRule.onNodeWithTag("offline_pack_delete_dismiss")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertTrue(deletedCodes.isEmpty())
        assertTrue("ja" in downloaded)

        // Confirm deletes pack.
        val _ = composeRule.onNodeWithTag("offline_pack_delete_ja").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_pack_delete_confirm")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("ja"), deletedCodes)
        assertFalse("ja" in downloaded)
    }

    @Test
    fun parcelVenueProfileSheetAndQuickPrefsDismissPreservesSavedProfile() {
        val app = RuntimeEnvironment.getApplication() as TestLinkpointApp
        val sp = app.getSharedPreferences("destructive_guard_venue_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD))
        val syntheticLocation = ParcelVenueLocation(
            gridScope = host.activeGridCacheKey.value,
            regionHandle = 123_456L,
            regionName = "Moonlight Cove",
            parcel = ParcelInfo(
                localId = 42,
                name = "Jazz Lounge",
                description = "",
                areaSqm = 1024,
                ownerId = UUID.randomUUID(),
                maxPrims = 300,
                totalPrims = 120,
                musicUrl = "",
                mediaUrl = "",
                parcelId = UUID.randomUUID(),
            ),
            isConnected = true,
        )

        var showSheet by mutableStateOf(true)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    if (showSheet) {
                        ParcelVenueProfileSheet(host = host, onClose = {})
                    } else {
                        ParcelVenueQuickPrefsCard(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            host.parcelVenueProfileController.onLocationChanged(syntheticLocation)
            val _ = host.saveCurrentParcelVenueProfile()
        }
        composeRule.waitForIdle()
        assertNotNull(host.parcelVenueProfileState.value.savedProfile)

        // Sheet delete button -> dismiss keeps profile.
        val _ = composeRule.onNodeWithTag("venue_profile_delete_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("venue_profile_delete_dismiss")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertNotNull(host.parcelVenueProfileState.value.savedProfile)

        // Quick-prefs delete icon -> dismiss keeps profile, then confirm deletes it.
        showSheet = false
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("quick_prefs_venue_delete_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("quick_prefs_venue_delete_dismiss")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertNotNull(host.parcelVenueProfileState.value.savedProfile)

        val _ = composeRule.onNodeWithTag("quick_prefs_venue_delete_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("quick_prefs_venue_delete_confirm")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertNull(host.parcelVenueProfileState.value.savedProfile)
    }

    @Test
    fun graphicsResetShowsUndoSnackbarAndRestoresPreviousGraphicsSnapshot() {
        val app = RuntimeEnvironment.getApplication() as TestLinkpointApp
        val host = app.host
        host.applyGraphicsPreset(GraphicsPreset.HIGH)
        host.setDrawDistanceMeters(224f)
        val priorSnapshot = host.currentGraphicsSnapshot()

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snack) {
                    Box(Modifier.fillMaxSize()) {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.DAYLIGHT)
                        }
                        LinkpointSnackbarHost(hostState = snack)
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("settings_graphics_reset_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(
            "Reset button should change draw distance back to recommended",
            host.currentGraphicsSnapshot() != priorSnapshot,
        )

        val _ = composeRule.onNodeWithTag("undo_snackbar_action")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(priorSnapshot, host.currentGraphicsSnapshot())
    }

    @Test
    fun chatTextColorsResetShowsUndoSnackbarAndRestoresExactColorMap() {
        val app = RuntimeEnvironment.getApplication() as TestLinkpointApp
        val host = app.host
        host.setChatTextColor(ChatColorSource.FRIENDS, ChatDisplayPrefs.PRESET_COLOR_ARGBS[1])
        host.setChatTextColor(ChatColorSource.GROUP, ChatDisplayPrefs.PRESET_COLOR_ARGBS[2])
        val priorColors = host.chatTextColors.value.toMap()
        assertEquals(2, priorColors.size)

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snack) {
                    Box(Modifier.fillMaxSize()) {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            SettingsChatDisplaySection(host = host)
                        }
                        LinkpointSnackbarHost(hostState = snack)
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("settings_chat_text_colors_reset").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(host.chatTextColors.value.isEmpty())

        val _ = composeRule.onNodeWithTag("undo_snackbar_action")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(priorColors, host.chatTextColors.value)
    }

    @Test
    fun soundScreenLiveSpatialMixerResetShowsUndoSnackbarAndRestoresOverrides() {
        val app = RuntimeEnvironment.getApplication() as TestLinkpointApp
        val host = app.host
        val boomboxId = UUID.randomUUID()
        val fountainId = UUID.randomUUID()
        host.openSoundTargetKey.value = SOUND_LOCAL_3D_PANEL_KEY

        lateinit var snackbarHostState: SnackbarHostState
        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            snackbarHostState = snack
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snack) {
                    Box(Modifier.fillMaxSize()) {
                        SoundScreen(host = host)
                        LinkpointSnackbarHost(
                            hostState = snack,
                            modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            host.soundController.setSourceGain(boomboxId, 0.30f)
            val _ = host.soundController.toggleSessionMute(fountainId)
        }
        composeRule.waitForIdle()
        val priorOverrides = host.soundController.sourceOverrides.value
        assertTrue(priorOverrides.hasOverrides)

        val _ = composeRule.onNodeWithTag("sound_live_mixer_accordion")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("live_spatial_mixer_reset_all")
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertFalse(host.soundController.sourceOverrides.value.hasOverrides)
        composeRule.waitUntil(timeoutMillis = 5_000L) { snackbarHostState.currentSnackbarData != null }

        val _ = composeRule.onNodeWithTag("undo_snackbar_action")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(priorOverrides, host.soundController.sourceOverrides.value)
    }
}
