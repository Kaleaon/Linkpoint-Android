package app.linkpoint.viewer.ui

import android.view.KeyEvent
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import app.linkpoint.core.audio.MediaFilterSnapshot
import app.linkpoint.core.commerce.CurrencyQuote
import app.linkpoint.core.commerce.CurrencyQuoteResult
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.AvatarClassifiedDetail
import app.linkpoint.core.model.AvatarGroupEntry
import app.linkpoint.core.model.EventDirectoryInfo
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupMember
import app.linkpoint.core.model.GroupRoleData
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationPayload
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.RegionRestartState
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.PendingObjectImInfo
import app.linkpoint.viewer.R
import app.linkpoint.viewer.chat.PendingModelDownloadPrompt
import app.linkpoint.viewer.data.MerchantReplyTemplate
import app.linkpoint.viewer.data.ResidentStoreGroup
import app.linkpoint.viewer.data.ResidentStoreGroupSummary
import app.linkpoint.viewer.data.ResidentVaultPreview
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.TenantLeaseRecord
import app.linkpoint.viewer.input.GamepadButtonSpec
import app.linkpoint.viewer.input.GamepadZone
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.theme.EditableThemeToken
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.BuyLindenSheet
import app.linkpoint.viewer.ui.components.HingeSafeModalFrame
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.qr.QrPhotoPickerFallbackDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.ZoneOffset
import java.util.UUID

/**
 * Promoted embedded user-facing overlay entries discovered across `app/src/main/kotlin/app/linkpoint/viewer/ui/`
 * after widening [app.linkpoint.core.EmbeddedOverlayScanner] to scan all `.kt` UI files and shrinking
 * [OverlayMatrixCompletenessTest]'s helper allowlist.
 *
 * Appended to [OverlayRegistry.CONCRETE_ENTRIES] so every entry is verified across the full
 * [OverlayFormFactorMatrixComposeRobolectricTest] matrix (including 320dp at 1.5x and 2.0x font scale).
 */
internal object OverlayRegistryEmbeddedEntries {

    private val sampleGroupInfo = GroupInfo(
        id = OverlayFixtureFactory.GROUP_ID,
        name = "Ahern Builders Guild",
        acceptNotices = true,
        powers = -1L,
    )

    private val sampleGroupRole = GroupRoleData(
        roleId = OverlayFixtureFactory.SCRIPT_ITEM_ID,
        name = "Event Host",
        title = "Ahern Event Host",
        description = "Organizes weekend build showcases and sandboxes.",
        powers = 0L,
        memberCount = 4,
    )

    private val sampleGroupMember = GroupMember(
        agentId = OverlayFixtureFactory.PARTNER_ID,
        contribution = 512,
        onlineStatus = "Online",
        agentPowers = 0L,
        title = "Builder",
        isOwner = false,
    )

    private fun newFixtureInventoryUiState(configure: InventoryUiState.() -> Unit): InventoryUiState = InventoryUiState(
        initialLayoutMode = InventoryLayoutMode.LIST,
        onPersistLayoutMode = {},
        initialRecentsStripCollapsed = false,
        onPersistRecentsStripCollapsed = {},
        getLastFailedRefreshFolderId = { null },
        setLastFailedRefreshFolderId = {},
        getNotecardEditorMode = { null },
        setNotecardEditorMode = {},
        getLinkManagerRequest = { null },
        setLinkManagerRequest = {},
    ).apply(configure)

    @androidx.compose.runtime.Composable
    private fun RenderInventoryInlineDialogFixture(
        host: app.linkpoint.viewer.ViewerHost,
        configure: InventoryUiState.() -> Unit,
    ) {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        val snack = remember { SnackbarHostState() }
        val inv = host.session.inventory.value
        val uiState = remember(host) { newFixtureInventoryUiState(configure) }
        val filterState = remember { InventoryFilterState() }
        InventoryScreenModalsHost(
            host = host,
            ctx = ctx,
            uiState = uiState,
            inv = inv,
            isOutfitSwapBusy = false,
            crawlProgress = InventoryCrawlProgress(),
            uiScope = scope,
            snack = snack,
            filterState = filterState,
            hasPersistedLastLogoff = false,
            trashId = OverlayFixtureFactory.UNPACK_TRASH_FOLDER_ID,
            lostAndFoundId = OverlayFixtureFactory.UNPACK_RECEIVED_FOLDER_ID,
            selectedTargets = emptyList(),
            bulkCaps = InventoryBulkCapabilities(),
            clearActiveSelection = {},
            clearSearchAndFilters = {},
            applyFindOriginalResolution = {},
            runMutation = { _, _ -> null },
            onPasteClipboard = {},
            onPasteClipboardAsLink = {},
            runBulkOperation = { _, _, _, _, _ -> },
            folders = inv.folders.values.toList(),
            items = inv.items.values.flatten(),
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    val ENTRIES: List<ConcreteOverlayEntry> = listOf(
        // --- Newly discovered overlays from widened full-directory scanner ---
        ConcreteOverlayEntry(
            surfaceId = "appearance_bottom_sheet",
            displayName = "Appearance Bottom Sheet",
            relativeFilePath = "AppearancePicker.kt",
            composableSymbol = "AppearanceBottomSheet",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rootTag = "appearance_bottom_sheet",
            rendersAsDialog = true,
            content = { host ->
                AppearanceBottomSheet(
                    host = host,
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "body_shape_studio",
            displayName = "Body Shape Studio",
            relativeFilePath = "BodyShapeStudio.kt",
            composableSymbol = "BodyShapeStudioSheet",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rootTag = "body_shape_studio",
            content = { host ->
                BodyShapeStudioSheet(
                    host = host,
                    onClose = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "build_studio_grid_options_dialog",
            displayName = "Build Studio Grid Options Dialog",
            relativeFilePath = "BuildStudioGridControls.kt",
            composableSymbol = "BuildStudioGridOptionsDialog",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rootTag = "build_studio_grid_options_dialog",
            rendersAsDialog = true,
            content = { host ->
                BuildStudioGridOptionsDialog(
                    host = host,
                    settings = BuildGridSettings(),
                    onDismiss = {},
                    onSave = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "chat_message_action_sheet",
            displayName = "Chat Message Action Sheet",
            relativeFilePath = "ChatRichContent.kt",
            composableSymbol = "ChatMessageActionSheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "chat_message_action_sheet",
            rendersAsDialog = true,
            content = { _ ->
                ChatMessageActionSheet(
                    target = ChatMessageActionTarget(
                        messageId = 42L,
                        senderId = OverlayFixtureFactory.PARTNER_ID,
                        senderName = "Maya Linden",
                        bodyText = "Meet at Ahern Welcome Hub in 10 minutes!",
                        isOutgoing = false,
                        isObject = false,
                        canBlock = true,
                        isMuted = false,
                    ),
                    onDismiss = {},
                    onOpenProfile = { _, _ -> },
                    onCopyMessage = {},
                    onToggleBlock = { _, _, _, _ -> },
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "im_compose_resident_sheet",
            displayName = "IM Compose Resident Sheet",
            relativeFilePath = "ChatRichContent.kt",
            composableSymbol = "ImComposeResidentSheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "im_compose_resident_sheet",
            rendersAsDialog = true,
            content = { host ->
                ImComposeResidentSheet(
                    host = host,
                    isConnected = true,
                    onDismiss = {},
                    onSelectResident = { _, _ -> },
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "conference_participant_picker_sheet",
            displayName = "Conference Participant Picker Sheet",
            relativeFilePath = "ChatRichContent.kt",
            composableSymbol = "ConferenceParticipantPickerSheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "conference_participant_picker_sheet",
            rendersAsDialog = true,
            content = { host ->
                ConferenceParticipantPickerSheet(
                    host = host,
                    isConnected = true,
                    title = "Add Participants",
                    subtitle = "Choose friends to invite to this conference.",
                    confirmLabel = { count -> "Invite ($count)" },
                    excludedIds = emptySet(),
                    onDismiss = {},
                    onConfirm = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "assign_gamepad_button_dialog",
            displayName = "Assign Gamepad Button Dialog",
            relativeFilePath = "ControllerMappingDiagram.kt",
            composableSymbol = "AssignGamepadButtonDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "assign_gamepad_button_dialog",
            rendersAsDialog = true,
            content = { _ ->
                AssignGamepadButtonDialog(
                    buttonSpec = GamepadButtonSpec(
                        keyCode = KeyEvent.KEYCODE_BUTTON_A,
                        shortGlyph = "A",
                        fullName = "A Button",
                        zone = GamepadZone.FACE,
                        secondLifeHint = "Jump / Fly Up",
                        fullNameRes = R.string.app_name,
                        secondLifeHintRes = R.string.app_name,
                    ),
                    config = InputConfig(),
                    onBindAction = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "grid_search_classified_detail_dialog",
            displayName = "Grid Search Classified Detail Dialog",
            relativeFilePath = "GridSearchCardMetadata.kt",
            composableSymbol = "GridSearchClassifiedDetailDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "grid_search_classified_detail_dialog",
            rendersAsDialog = true,
            content = { _ ->
                GridSearchClassifiedDetailDialog(
                    detail = AvatarClassifiedDetail(
                        classifiedId = OverlayFixtureFactory.NOTECARD_ITEM_ID,
                        creatorId = OverlayFixtureFactory.PARTNER_ID,
                        creationDate = OverlayFixtureFactory.BASE_EPOCH_MS / 1000L,
                        expirationDate = (OverlayFixtureFactory.BASE_EPOCH_MS / 1000L) + 86_400L * 7L,
                        category = 1,
                        name = "Ahern Craft Market",
                        description = "Weekly showcase of PBR lanterns, landscaping, and scripts.",
                        parcelId = OverlayFixtureFactory.PARCEL_ID,
                        parentEstate = 1L,
                        snapshotId = OverlayFixtureFactory.TEXTURE_ITEM_ID,
                        simName = "Ahern",
                        posGlobalX = 256128.0,
                        posGlobalY = 256128.0,
                        posGlobalZ = 24.0,
                        parcelName = "Ahern Commons Lot 7",
                        flags = 0,
                        priceForListing = 50,
                    ),
                    isConnected = true,
                    onOpenCreatorProfile = {},
                    onShowOnMap = {},
                    onTeleport = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "language_picker_sheet",
            displayName = "Language Picker Sheet",
            relativeFilePath = "LanguagePicker.kt",
            composableSymbol = "LanguagePickerSheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "language_picker_sheet",
            rendersAsDialog = true,
            content = { host ->
                LanguagePickerSheet(
                    host = host,
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "lsl_experience_profile_sheet",
            displayName = "LSL Experience Profile Sheet",
            relativeFilePath = "LslScriptEditorExperienceStrip.kt",
            composableSymbol = "LslExperienceProfileSheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "lsl_experience_profile_sheet",
            rendersAsDialog = true,
            content = { host ->
                LslExperienceProfileSheet(
                    host = host,
                    experienceId = OverlayFixtureFactory.GROUP_ID,
                    state = LslScriptExperienceState(
                        capabilitiesAvailable = true,
                        metadataLoaded = true,
                        initialExperienceId = OverlayFixtureFactory.GROUP_ID,
                        useExperience = true,
                    ),
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "runtime_permission_recovery_dialog",
            displayName = "Runtime Permission Recovery Dialog",
            relativeFilePath = "MicrophonePermissionController.kt",
            composableSymbol = "RuntimePermissionRecoveryDialog",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            rootTag = "mic_permission_recovery_dialog",
            rendersAsDialog = true,
            content = { _ ->
                RuntimePermissionRecoveryDialog(
                    config = microphoneRecoveryConfig(MicrophonePermissionReason.VOICE),
                    onOpenSettings = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "offline_lsl_script_editor_modal",
            displayName = "Offline LSL Script Editor Modal",
            relativeFilePath = "OfflineBuildStudioContentEditors.kt",
            composableSymbol = "OfflineLslScriptEditorModal",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rootTag = "offline_lsl_script_editor_modal",
            rendersAsDialog = true,
            content = { _ ->
                OfflineLslScriptEditorModal(
                    scriptName = "LanternController.lsl",
                    initialSource = "default {\n    state_entry() {\n        llSay(0, \"Ready\");\n    }\n}\n",
                    readOnly = false,
                    onDismiss = {},
                    onSave = { _, _ -> true },
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "offline_notecard_editor_modal",
            displayName = "Offline Notecard Editor Modal",
            relativeFilePath = "OfflineBuildStudioContentEditors.kt",
            composableSymbol = "OfflineNotecardEditorModal",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "offline_notecard_editor_dialog",
            rendersAsDialog = true,
            content = { _ ->
                OfflineNotecardEditorModal(
                    notecardName = "Welcome Guide",
                    initialBody = "Welcome to Ahern Commons.\nUse the Build Studio to prototype offline.",
                    readOnly = false,
                    onDismiss = {},
                    onSave = { _, _ -> true },
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "offline_build_studio_discard_edits_dialog",
            displayName = "Offline Build Studio Discard Edits Dialog",
            relativeFilePath = "OfflineBuildStudioObjectEditGuard.kt",
            composableSymbol = "OfflineBuildStudioDiscardEditsDialog",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            rootTag = "offline_build_studio_discard_edits_dialog",
            rendersAsDialog = true,
            content = { _ ->
                OfflineBuildStudioDiscardEditsDialog(
                    onConfirm = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "profile_inventory_texture_picker_dialog",
            displayName = "Profile Inventory Texture Picker Dialog",
            relativeFilePath = "ProfileInventoryTexturePicker.kt",
            composableSymbol = "InventoryTexturePickerDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "profile_inventory_texture_picker_dialog",
            rendersAsDialog = true,
            content = { host ->
                InventoryTexturePickerDialog(
                    host = host,
                    slot = ProfilePortraitSlot.SECOND_LIFE,
                    onSelectTexture = {},
                    onDismiss = {},
                    filterDispatcher = Dispatchers.Unconfined,
                    onFetchFolders = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "edit_display_name_dialog",
            displayName = "Edit Display Name Dialog",
            relativeFilePath = "ProfileInventoryTexturePicker.kt",
            composableSymbol = "EditDisplayNameDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "edit_display_name_dialog",
            rendersAsDialog = true,
            content = { host ->
                EditDisplayNameDialog(
                    host = host,
                    currentAvatarName = null,
                    onUpdated = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "profile_group_inspector_dialog",
            displayName = "Profile Group Inspector Dialog",
            relativeFilePath = "ProfileInventoryTexturePicker.kt",
            composableSymbol = "ProfileGroupInspectorDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "profile_group_inspector_dialog",
            rendersAsDialog = true,
            content = { host ->
                ProfileGroupInspectorDialog(
                    host = host,
                    group = AvatarGroupEntry(
                        groupId = OverlayFixtureFactory.GROUP_ID,
                        groupName = "Ahern Builders Guild",
                        groupTitle = "Member",
                    ),
                    onDismiss = {},
                    loadGroupProfile = { null },
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "quick_prefs_reset_layout_dialog",
            displayName = "Quick Prefs Reset Layout Dialog",
            relativeFilePath = "QuickPrefsEditMode.kt",
            composableSymbol = "QuickPrefsResetLayoutDialog",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            rootTag = "quick_prefs_reset_layout_dialog",
            rendersAsDialog = true,
            content = { _ ->
                QuickPrefsResetLayoutDialog(
                    onDismiss = {},
                    onConfirmReset = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "quick_prefs_add_setting_sheet",
            displayName = "Quick Prefs Add Setting Sheet",
            relativeFilePath = "QuickPrefsEditMode.kt",
            composableSymbol = "QuickPrefsAddSettingSheet",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "quick_prefs_add_setting_sheet",
            rendersAsDialog = true,
            content = { _ ->
                QuickPrefsAddSettingSheet(
                    pinnedPrefKeys = emptySet(),
                    onPinSetting = {},
                    onUnpinSetting = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "rlva_inventory_locked_modal_dialog",
            displayName = "RLVa Inventory Locked Modal Dialog",
            relativeFilePath = "RlvaInventoryGuard.kt",
            composableSymbol = "RlvaInventoryLockedModalDialog",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            rootTag = "rlva_inventory_locked_dialog",
            rendersAsDialog = true,
            content = { host ->
                RlvaInventoryLockedModalDialog(
                    host = host,
                    title = "Inventory Restricted",
                    testTag = "rlva_inventory_locked_dialog",
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "rlva_texture_view_locked_modal_dialog",
            displayName = "RLVa Texture View Locked Modal Dialog",
            relativeFilePath = "RlvaInventoryGuard.kt",
            composableSymbol = "RlvaTextureViewLockedModalDialog",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            rootTag = "rlva_texture_view_locked_dialog",
            rendersAsDialog = true,
            content = { host ->
                RlvaTextureViewLockedModalDialog(
                    host = host,
                    title = "Texture Preview Restricted",
                    testTag = "rlva_texture_view_locked_dialog",
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "uri_inspector_loading_dialog",
            displayName = "URI Inspector Loading Dialog",
            relativeFilePath = "UriInspectorScaffolds.kt",
            composableSymbol = "UriInspectorLoadingDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "uri_inspector_loading_dialog",
            rendersAsDialog = true,
            content = { _ ->
                UriInspectorLoadingDialog(
                    title = "Loading Group",
                    loadingMessage = "Fetching group details from grid…",
                    onDismiss = {},
                    dialogTestTag = "uri_inspector_loading_dialog",
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "uri_inspector_error_dialog",
            displayName = "URI Inspector Error Dialog",
            relativeFilePath = "UriInspectorScaffolds.kt",
            composableSymbol = "UriInspectorErrorDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "uri_inspector_error_dialog",
            rendersAsDialog = true,
            content = { _ ->
                UriInspectorErrorDialog(
                    title = "Unable to Load Parcel",
                    message = "Region timed out while fetching parcel metadata.",
                    fallbackMessage = "Could not load details.",
                    onRetry = {},
                    onDismiss = {},
                    dialogTestTag = "uri_inspector_error_dialog",
                    retryTestTag = "uri_inspector_error_retry",
                    closeTestTag = "uri_inspector_error_close",
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "uri_inspector_loading_sheet",
            displayName = "URI Inspector Loading Sheet",
            relativeFilePath = "UriInspectorScaffolds.kt",
            composableSymbol = "UriInspectorLoadingSheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "uri_inspector_loading_sheet",
            rendersAsDialog = true,
            content = { _ ->
                UriInspectorLoadingSheet(
                    title = "Loading Experience",
                    loadingMessage = "Fetching experience profile…",
                    onDismiss = {},
                    sheetTestTag = "uri_inspector_loading_sheet",
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "uri_inspector_error_sheet",
            displayName = "URI Inspector Error Sheet",
            relativeFilePath = "UriInspectorScaffolds.kt",
            composableSymbol = "UriInspectorErrorSheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "uri_inspector_error_sheet",
            rendersAsDialog = true,
            content = { _ ->
                UriInspectorErrorSheet(
                    title = "Experience Unavailable",
                    message = "Could not load experience details while offline.",
                    fallbackMessage = "Could not load details.",
                    onRetry = {},
                    onDismiss = {},
                    sheetTestTag = "uri_inspector_error_sheet",
                    retryTestTag = "uri_inspector_sheet_retry",
                    closeTestTag = "uri_inspector_sheet_close",
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "dance_sync_invite_nearby_dialog",
            displayName = "Dance Sync Invite Nearby Dialog",
            relativeFilePath = "WorldAoDanceDeckPane.kt",
            composableSymbol = "DanceSyncInviteNearbyDialog",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "ao_dance_invite_dialog",
            rendersAsDialog = true,
            content = { _ ->
                DanceSyncInviteNearbyDialog(
                    nearbyAvatars = listOf(
                        NearbyAvatar(
                            id = OverlayFixtureFactory.PARTNER_ID,
                            name = "Maya Linden",
                            x = 128,
                            y = 132,
                            z = 24,
                            distance = 4.0,
                        ),
                    ),
                    selfId = OverlayFixtureFactory.SELF_ID,
                    alreadyJoinedIds = emptySet(),
                    onInvite = { _, _ -> },
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "world_map_controls_sheet",
            displayName = "World Map Controls Sheet",
            relativeFilePath = "WorldMapSearchAndControls.kt",
            composableSymbol = "WorldMapControlsSheet",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "map_controls_sheet",
            rendersAsDialog = true,
            content = { _ ->
                WorldMapControlsSheet(
                    mapBlocksLoading = false,
                    onRefresh = {},
                    onJumpToGrid = {},
                    onOpenLegend = {},
                    onPanWest = {},
                    onPanNorth = {},
                    onPanSouth = {},
                    onPanEast = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "qr_photo_picker_fallback_dialog",
            displayName = "QR Photo Picker Fallback Dialog",
            relativeFilePath = "qr/QrCodeScanner.kt",
            composableSymbol = "QrPhotoPickerFallbackDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "qr_photo_picker_fallback_dialog",
            rendersAsDialog = true,
            content = { _ ->
                QrPhotoPickerFallbackDialog(
                    onDismiss = {},
                    onChooseImage = {},
                )
            },
        ),

        // --- Previously allowlisted overlays promoted to OverlayRegistry ---
        ConcreteOverlayEntry(
            surfaceId = "estate_covenant_notecard_picker_sheet",
            displayName = "Estate Covenant Notecard Picker Sheet",
            relativeFilePath = "EstateCovenantTab.kt",
            composableSymbol = "EstateCovenantNotecardPickerSheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "estate_covenant_notecard_picker_sheet",
            rendersAsDialog = true,
            content = { host ->
                EstateCovenantNotecardPickerSheet(
                    host = host,
                    onSelectNotecard = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "estate_message_dialog",
            displayName = "Estate Message Dialog",
            relativeFilePath = "EstateCovenantTab.kt",
            composableSymbol = "EstateMessageDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "estate_message_dialog",
            rendersAsDialog = true,
            content = { host ->
                EstateMessageDialog(
                    host = host,
                    canEdit = true,
                    disconnectedMsg = "Connect to send an estate message.",
                    onDismiss = {},
                    onStatus = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "grid_search_event_detail_dialog",
            displayName = "Grid Search Event Detail Dialog",
            relativeFilePath = "GridSearchDetailDialogs.kt",
            composableSymbol = "GridSearchEventDetailDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "grid_search_event_detail_dialog",
            rendersAsDialog = true,
            content = { _ ->
                GridSearchEventDetailDialog(
                    info = EventDirectoryInfo(
                        eventId = 1001L,
                        creator = "Maya Linden",
                        name = "Ahern PBR Lighting Clinic",
                        category = "Education",
                        description = "Hands-on walkthrough of reflection probes and PBR materials.",
                        date = "2026-12-29 14:00",
                        dateUtc = OverlayFixtureFactory.BASE_EPOCH_MS / 1000L,
                        durationMinutes = 60L,
                        cover = 0L,
                        amount = 0L,
                        simName = "Ahern",
                        globalX = 256128.0,
                        globalY = 256128.0,
                        globalZ = 24.0,
                        eventFlags = 0L,
                    ),
                    ownerId = OverlayFixtureFactory.PARTNER_ID,
                    hasEventDraft = false,
                    hasExistingReminder = false,
                    isConnected = true,
                    onSaveCalendar = {},
                    onRemindMe = {},
                    onOpenHostProfile = {},
                    onShowOnMap = {},
                    onTeleport = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "post_group_notice_dialog",
            displayName = "Post Group Notice Dialog",
            relativeFilePath = "PostGroupNoticeDialog.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "post_group_notice_dialog",
            rendersAsDialog = true,
            content = { host ->
                PostGroupNoticeDialog(
                    host = host,
                    group = sampleGroupInfo,
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "invite_group_member_dialog",
            displayName = "Invite Group Member Dialog",
            relativeFilePath = "InviteGroupMemberDialog.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "invite_group_member_dialog",
            rendersAsDialog = true,
            content = { host ->
                InviteGroupMemberDialog(
                    host = host,
                    group = sampleGroupInfo,
                    roles = listOf(sampleGroupRole),
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "map_bookmark_dialog",
            displayName = "Map Bookmark Dialog",
            relativeFilePath = "MapInspectorUi.kt",
            composableSymbol = "MapBookmarkDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "map_bookmark_dialog",
            rendersAsDialog = true,
            content = { host ->
                val scope = rememberCoroutineScope()
                val snack = remember { SnackbarHostState() }
                MapBookmarkDialog(
                    host = host,
                    isConnected = true,
                    disconnectedMsg = "Connect to save landmarks.",
                    scope = scope,
                    snack = snack,
                    bookmarkNameInput = "Ahern Welcome Hub",
                    onBookmarkNameInputChange = {},
                    bookmarkPinToFavorites = true,
                    onBookmarkPinToFavoritesChange = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "map_slurl_qr_sheet",
            displayName = "Map SLURL QR Sheet",
            relativeFilePath = "MapInspectorUi.kt",
            composableSymbol = "MapSlurlQrSheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "map_slurl_qr_sheet",
            rendersAsDialog = true,
            content = { _ ->
                val posFlow = remember { MutableStateFlow<Vec3?>(Vec3(128f, 128f, 24f)) }
                MapSlurlQrSheet(
                    agentPositionFlow = posFlow,
                    qrRegion = "Ahern",
                    qrX = 128,
                    qrY = 128,
                    parsedZ = 24,
                    fallbackZ = 24,
                    qrGridHost = "maps.secondlife.com",
                    onCopySlurl = {},
                    onDismiss = {},
                    onScanQrClick = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "routine_builder_sheet",
            displayName = "Routine Builder Sheet",
            relativeFilePath = "RoutineBuilderUi.kt",
            composableSymbol = "RoutineBuilderSheet",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rootTag = "routine_builder_sheet",
            rendersAsDialog = true,
            content = { _ ->
                RoutineBuilderSheet(
                    initialRoutine = null,
                    availableAoSetNames = listOf("Everyday Walk", "Formal Stand"),
                    availableOutfits = emptyList(),
                    availableLandmarks = emptyList(),
                    onDismiss = {},
                    onSave = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "routines_and_rules_dialog",
            displayName = "Routines and Rules Dialog",
            relativeFilePath = "RoutinesAndRulesScreen.kt",
            composableSymbol = "RoutinesAndRulesDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "routines_and_rules_dialog",
            rendersAsDialog = true,
            content = { host ->
                RoutinesAndRulesDialog(
                    host = host,
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "inventory_resident_picker_dialog",
            displayName = "Inventory Resident Picker Dialog",
            relativeFilePath = "InventoryDialogs.kt",
            composableSymbol = "ResidentPickerDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "inventory_resident_picker_dialog",
            rendersAsDialog = true,
            content = { host ->
                ResidentPickerDialog(
                    target = null,
                    requiresNoCopyConfirm = false,
                    host = host,
                    onDismiss = {},
                    onConfirmShare = { _, _ -> },
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "manage_media_sites_dialog",
            displayName = "Manage Media Sites Dialog",
            relativeFilePath = "MediaFilterDialogs.kt",
            composableSymbol = "ManageMediaSitesDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "manage_media_sites_dialog",
            rendersAsDialog = true,
            content = { _ ->
                ManageMediaSitesDialog(
                    snapshot = MediaFilterSnapshot(
                        allowedDomains = listOf("secondlife.com", "ahern-radio.example"),
                    ),
                    onAddAllowed = { true },
                    onAddBlocked = { true },
                    onRemoveAllowed = { true },
                    onRemoveBlocked = { true },
                    onClearSessionDecisions = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "rename_outfit_dialog",
            displayName = "Rename Outfit Dialog",
            relativeFilePath = "OutfitBomDialogs.kt",
            composableSymbol = "RenameOutfitDialog",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rootTag = "rename_outfit_dialog",
            rendersAsDialog = true,
            content = { host ->
                RenameOutfitDialog(
                    host = host,
                    initialName = "Evening Explorer",
                    onDismiss = {},
                    onRename = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "attachment_point_picker_dialog",
            displayName = "Attachment Point Picker Dialog",
            relativeFilePath = "OutfitBomDialogs.kt",
            composableSymbol = "AttachmentPointPickerDialog",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rootTag = "attachment_point_picker_dialog",
            rendersAsDialog = true,
            content = { _ ->
                AttachmentPointPickerDialog(
                    itemName = "Ahern Plaza Lantern",
                    onDismiss = {},
                    onSelect = { _, _, _ -> },
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "save_shape_as_dialog",
            displayName = "Save Shape As Dialog",
            relativeFilePath = "OutfitBomDialogs.kt",
            composableSymbol = "SaveShapeAsDialog",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rootTag = "save_shape_as_dialog",
            rendersAsDialog = true,
            content = { host ->
                SaveShapeAsDialog(
                    host = host,
                    initialName = "Ahern Shape v2",
                    onDismiss = {},
                    onSave = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "save_to_outfit_confirm_dialog",
            displayName = "Save to Outfit Confirmation Dialog",
            relativeFilePath = "OutfitsFolderActionDialogs.kt",
            composableSymbol = "SaveToOutfitConfirmDialog",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rootTag = "save_to_outfit_confirm_dialog",
            rendersAsDialog = true,
            content = { _ ->
                SaveToOutfitConfirmDialog(
                    targetFolder = InventoryFolder(
                        id = UUID(0L, 101L),
                        parentId = UUID(0L, 100L),
                        name = "Neon Nightclub",
                        typeDefault = 47,
                        version = 1,
                    ),
                    confirmEnabled = true,
                    onDismiss = {},
                    onConfirm = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "create_outfit_folder_dialog",
            displayName = "Create Outfit Folder Dialog",
            relativeFilePath = "OutfitsFolderActionDialogs.kt",
            composableSymbol = "CreateOutfitFolderDialog",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rootTag = "outfits_new_folder_dialog",
            rendersAsDialog = true,
            content = { host ->
                CreateOutfitFolderDialog(
                    host = host,
                    parentLabel = "My Outfits",
                    confirmEnabled = true,
                    onDismiss = {},
                    onCreate = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "move_outfit_to_folder_dialog",
            displayName = "Move Outfit to Folder Dialog",
            relativeFilePath = "OutfitsFolderActionDialogs.kt",
            composableSymbol = "MoveOutfitToFolderDialog",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rootTag = "move_outfit_folder_dialog",
            rendersAsDialog = true,
            content = { _ ->
                MoveOutfitToFolderDialog(
                    targetFolder = InventoryFolder(
                        id = UUID(0L, 101L),
                        parentId = UUID(0L, 100L),
                        name = "Neon Nightclub",
                        typeDefault = 47,
                        version = 1,
                    ),
                    destinations = listOf(
                        OutfitMoveDestination(
                            folderId = UUID(0L, 100L),
                            label = "My Outfits",
                            depth = 0,
                            isCurrentParent = true,
                        ),
                        OutfitMoveDestination(
                            folderId = UUID(0L, 102L),
                            label = "Formal",
                            depth = 1,
                            isCurrentParent = false,
                        ),
                    ),
                    confirmEnabled = true,
                    onDismiss = {},
                    onMove = { _, _ -> },
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "parcel_eject_confirm_dialog",
            displayName = "Parcel Eject Confirm Dialog",
            relativeFilePath = "ParcelModerationDialogs.kt",
            composableSymbol = "ParcelEjectConfirmDialog",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            rootTag = "parcel_eject_dialog",
            rendersAsDialog = true,
            content = { _ ->
                ParcelEjectConfirmDialog(
                    residentName = "Griefer Resident",
                    isConnected = true,
                    testTagPrefix = "parcel_eject",
                    onEjectAndBan = {},
                    onEjectOnly = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "profile_friend_controls_dialog",
            displayName = "Profile Friend Controls Dialog",
            relativeFilePath = "ProfileSocialSheets.kt",
            composableSymbol = "ProfileFriendControlsDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "profile_friend_controls_dialog",
            rendersAsDialog = true,
            content = { host ->
                ProfileFriendControlsDialog(
                    host = host,
                    friend = Friend(
                        id = OverlayFixtureFactory.PARTNER_ID,
                        name = "Maya Linden",
                        online = true,
                        rightsGiven = 1,
                        rightsHas = 1,
                    ),
                    residentName = "Maya Linden",
                    isConnected = true,
                    onStatus = { _, _ -> },
                    onFriendRemoved = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "invite_resident_to_group_dialog",
            displayName = "Invite Resident to Group Dialog",
            relativeFilePath = "ProfileSocialSheets.kt",
            composableSymbol = "InviteResidentToGroupDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "invite_resident_to_group_dialog",
            rendersAsDialog = true,
            content = { host ->
                InviteResidentToGroupDialog(
                    host = host,
                    inviteeId = OverlayFixtureFactory.PARTNER_ID,
                    inviteeName = "Maya Linden",
                    onInvited = {},
                    onError = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "uri_object_im_info_sheet",
            displayName = "URI Object IM Info Sheet",
            relativeFilePath = "ViewerUriActionSheets.kt",
            composableSymbol = "UriObjectImInfoSheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "uri_object_im_info_sheet",
            rendersAsDialog = true,
            content = { _ ->
                UriObjectImInfoSheet(
                    info = PendingObjectImInfo(
                        objectId = OverlayFixtureFactory.OBJECT_ID,
                        name = "Ahern Plaza Kiosk",
                        ownerId = OverlayFixtureFactory.PARTNER_ID,
                        slurl = null,
                        rawSlurl = "secondlife://Ahern/128/128/24",
                        groupOwned = false,
                        sourceLabel = "IM Notification",
                    ),
                    ownerName = "Maya Linden",
                    onDismiss = {},
                    onOpenOwner = { _, _ -> },
                    onTeleportToSlurl = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "offline_language_packs_sheet",
            displayName = "Offline Language Packs Sheet",
            relativeFilePath = "ChatTranslationSettingsSection.kt",
            composableSymbol = "OfflineLanguagePacksSheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "offline_language_packs_sheet",
            rendersAsDialog = true,
            content = { _ ->
                OfflineLanguagePacksSheet(
                    downloadedModels = setOf("en", "es"),
                    packStates = emptyMap(),
                    onDownload = {},
                    onDelete = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "translation_target_language_sheet",
            displayName = "Translation Target Language Sheet",
            relativeFilePath = "ChatTranslationSettingsSection.kt",
            composableSymbol = "TranslationTargetLanguageSheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "translation_target_language_sheet",
            rendersAsDialog = true,
            content = { _ ->
                TranslationTargetLanguageSheet(
                    selectedCode = "en",
                    onSelect = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "token_color_picker_dialog",
            displayName = "Token Color Picker Dialog",
            relativeFilePath = "CustomThemeStudioSection.kt",
            composableSymbol = "TokenColorPickerDialog",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rootTag = "token_color_picker_dialog",
            rendersAsDialog = true,
            content = { _ ->
                TokenColorPickerDialog(
                    token = EditableThemeToken(
                        key = "primary",
                        labelRes = R.string.app_name,
                    ),
                    initialHex = "#4C8AD2",
                    onColorChange = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "assign_member_roles_dialog",
            displayName = "Assign Member Roles Dialog",
            relativeFilePath = "GroupRoleAndBanDialogs.kt",
            composableSymbol = "AssignMemberRolesDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "assign_member_roles_dialog",
            rendersAsDialog = true,
            content = { _ ->
                AssignMemberRolesDialog(
                    member = sampleGroupMember,
                    memberName = "Maya Linden",
                    roles = listOf(sampleGroupRole),
                    initialAssignedRoleIds = setOf(sampleGroupRole.roleId),
                    ownerRoleId = OverlayFixtureFactory.ROOT_FOLDER_ID,
                    selfId = OverlayFixtureFactory.SELF_ID,
                    effectivePowers = -1L,
                    onSave = { _, _ -> null },
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "group_ban_confirm_dialog",
            displayName = "Group Ban Confirm Dialog",
            relativeFilePath = "GroupRoleAndBanDialogs.kt",
            composableSymbol = "BanConfirmDialog",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            rootTag = "group_ban_confirm_dialog",
            rendersAsDialog = true,
            content = { _ ->
                BanConfirmDialog(
                    targetName = "Griefer Resident",
                    groupName = "Ahern Builders Guild",
                    onConfirm = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "group_ban_resident_dialog",
            displayName = "Group Ban Resident Dialog",
            relativeFilePath = "GroupRoleAndBanDialogs.kt",
            composableSymbol = "BanResidentDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "group_ban_resident_dialog",
            rendersAsDialog = true,
            content = { host ->
                BanResidentDialog(
                    host = host,
                    knownNames = mapOf(OverlayFixtureFactory.PARTNER_ID to "Maya Linden"),
                    protectedIds = setOf(OverlayFixtureFactory.SELF_ID),
                    onSelectResident = { _, _ -> },
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "group_delete_role_confirm_dialog",
            displayName = "Group Delete Role Confirm Dialog",
            relativeFilePath = "GroupRoleAndBanDialogs.kt",
            composableSymbol = "DeleteRoleConfirmDialog",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            rootTag = "group_delete_role_confirm_dialog",
            rendersAsDialog = true,
            content = { _ ->
                DeleteRoleConfirmDialog(
                    role = sampleGroupRole,
                    groupName = "Ahern Builders Guild",
                    onConfirm = { null },
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "group_role_editor_dialog",
            displayName = "Group Role Editor Dialog",
            relativeFilePath = "GroupRoleAndBanDialogs.kt",
            composableSymbol = "RoleEditorDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "group_role_editor_dialog",
            rendersAsDialog = true,
            content = { host ->
                RoleEditorDialog(
                    host = host,
                    groupId = OverlayFixtureFactory.GROUP_ID,
                    existingRole = sampleGroupRole,
                    isOwnersRole = false,
                    effectivePowers = -1L,
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "create_group_dialog",
            displayName = "Create Group Dialog",
            relativeFilePath = "GroupSettingsDialogs.kt",
            composableSymbol = "CreateGroupDialog",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            rootTag = "create_group_dialog",
            rendersAsDialog = true,
            content = { host ->
                CreateGroupDialog(
                    host = host,
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "edit_group_info_dialog",
            displayName = "Edit Group Info Dialog",
            relativeFilePath = "GroupSettingsDialogs.kt",
            composableSymbol = "EditGroupInfoDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "edit_group_info_dialog",
            rendersAsDialog = true,
            content = { host ->
                EditGroupInfoDialog(
                    host = host,
                    group = sampleGroupInfo,
                    profile = null,
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "wearable_color_tint_picker_dialog",
            displayName = "Wearable Color Tint Picker Dialog",
            relativeFilePath = "WearableColorTintUi.kt",
            composableSymbol = "WearableColorTintPickerDialog",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rootTag = "wearable_color_tint_picker_dialog",
            rendersAsDialog = true,
            content = { _ ->
                WearableColorTintPickerDialog(
                    slotLabel = "Shirt Tint",
                    initialTint = Triple(0.3f, 0.55f, 0.82f),
                    onConfirm = { _, _, _ -> },
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "model_download_confirmation_dialog",
            displayName = "Model Download Confirmation Dialog",
            relativeFilePath = "ChatTranslationComponents.kt",
            composableSymbol = "ModelDownloadConfirmationDialog",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            rootTag = "model_download_confirmation_dialog",
            rendersAsDialog = true,
            content = { _ ->
                ModelDownloadConfirmationDialog(
                    prompt = PendingModelDownloadPrompt(
                        sourceLanguage = "ja",
                        targetLanguage = "en",
                        estimatedSizeMb = 32,
                        isMeteredConnection = false,
                        wifiOnlyEnabled = true,
                        messageId = 7L,
                        rawText = "こんにちは",
                    ),
                    onConfirm = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "rent_lease_editor_dialog",
            displayName = "Rent Lease Editor Dialog",
            relativeFilePath = "LandWatchdogLeaseEditors.kt",
            composableSymbol = "RentLeaseEditorDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "rent_lease_editor_dialog",
            rendersAsDialog = true,
            content = { _ ->
                RentLeaseEditorDialog(
                    initial = null,
                    defaultSlurl = "secondlife://Ahern/128/128/24",
                    defaultParcelName = "Ahern Commons Lot 7",
                    onSave = {},
                    onDismiss = {},
                    zoneId = ZoneOffset.UTC,
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "edit_landmark_dialog",
            displayName = "Edit Landmark Dialog",
            relativeFilePath = "PlacesDrawerLandmarkComponents.kt",
            composableSymbol = "EditLandmarkDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "landmark_edit_dialog",
            rendersAsDialog = true,
            content = { _ ->
                EditLandmarkDialog(
                    initialName = "Ahern Welcome Hub",
                    initialDescription = "Central mainland gathering plaza.",
                    enabled = true,
                    onDismiss = {},
                    onSave = { _, _ -> },
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "radar_presence_alerts_bottom_sheet",
            displayName = "Radar Presence Alerts Bottom Sheet",
            relativeFilePath = "RadarPresenceComponents.kt",
            composableSymbol = "RadarPresenceAlertsBottomSheet",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "radar_alerts_sheet",
            rendersAsDialog = true,
            content = { _ ->
                RadarPresenceAlertsBottomSheet(
                    chatRangeEnabled = true,
                    onChatRangeChange = {},
                    drawDistanceEnabled = true,
                    onDrawDistanceChange = {},
                    regionEnabled = false,
                    onRegionChange = {},
                    localChatEnabled = true,
                    onLocalChatChange = {},
                    toastEnabled = true,
                    onToastChange = {},
                    soundEnabled = false,
                    onSoundChange = {},
                    backgroundEnabled = false,
                    onBackgroundChange = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "shared_clear_all_grids_dialog",
            displayName = "Shared Clear All Grids Dialog",
            relativeFilePath = "SharedMultiGridCacheComponents.kt",
            composableSymbol = "SharedClearAllGridsDialog",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            rootTag = "shared_clear_all_grids_dialog",
            rendersAsDialog = true,
            content = { _ ->
                SharedClearAllGridsDialog(
                    totalReclaimableBytes = 128L * 1024L * 1024L,
                    onConfirm = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "shared_clear_current_grid_dialog",
            displayName = "Shared Clear Current Grid Dialog",
            relativeFilePath = "SharedMultiGridCacheComponents.kt",
            composableSymbol = "SharedClearCurrentGridDialog",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            rootTag = "shared_clear_current_grid_dialog",
            rendersAsDialog = true,
            content = { _ ->
                SharedClearCurrentGridDialog(
                    activeGridLabel = "Second Life (Agni)",
                    reclaimableBytes = 64L * 1024L * 1024L,
                    onConfirm = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "world_action_derender_confirm_dialog",
            displayName = "World Action Derender Confirm Dialog",
            relativeFilePath = "WorldActionSheetSections.kt",
            composableSymbol = "WorldActionDerenderConfirmDialog",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            rootTag = "world_action_derender_confirm_dialog",
            rendersAsDialog = true,
            content = { _ ->
                WorldActionDerenderConfirmDialog(
                    pendingDerenderPermTarget = OverlayFixtureFactory.OBJECT_ID to AssetBlacklistType.OBJECT,
                    displayName = "Ahern Plaza Lantern",
                    onConfirm = { _, _ -> },
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "world_action_inline_delete_confirm_drawer",
            displayName = "World Action Inline Delete Confirm Drawer",
            relativeFilePath = "WorldActionSheetSections.kt",
            composableSymbol = "WorldActionInlineDeleteConfirmDrawer",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "world_action_inline_delete_confirm_drawer",
            content = { host ->
                HingeSafeModalFrame(
                    paneContentAlignment = Alignment.TopCenter,
                    fillWindowWhenUnconstrained = false,
                    paneTestTag = "hinge_safe_world_action_delete_confirm_pane",
                ) {
                    WorldActionInlineDeleteConfirmDrawer(
                        session = host.session,
                        worldActionRoot = OverlayFixtureFactory.sampleSimObject(),
                        displayName = "Ahern Plaza Lantern",
                        rlvaAllowsEdit = true,
                        disconnectedMsg = "Connect to delete objects.",
                        onStatus = {},
                        onCancel = {},
                        onRequestPermanentDelete = {},
                        onDismissSheet = {},
                    )
                }
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "delete_hud_macro_confirm_dialog",
            displayName = "Delete HUD Macro Confirm Dialog",
            relativeFilePath = "WornHudPanel.kt",
            composableSymbol = "DeleteHudMacroConfirmDialog",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            rootTag = "delete_hud_macro_confirm_dialog",
            rendersAsDialog = true,
            content = { _ ->
                DeleteHudMacroConfirmDialog(
                    macroLabel = "Dance Preset #1",
                    confirmTestTag = "delete_hud_macro_confirm",
                    cancelTestTag = "delete_hud_macro_cancel",
                    onConfirm = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "detach_all_huds_confirm_dialog",
            displayName = "Detach All HUDs Confirm Dialog",
            relativeFilePath = "WornHudPanel.kt",
            composableSymbol = "DetachAllHudsConfirmDialog",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            rootTag = "detach_all_huds_confirm_dialog",
            rendersAsDialog = true,
            content = { _ ->
                DetachAllHudsConfirmDialog(
                    confirmEnabled = true,
                    confirmTestTag = "detach_all_huds_confirm",
                    cancelTestTag = "detach_all_huds_cancel",
                    onConfirm = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "drop_hud_confirm_dialog",
            displayName = "Drop HUD Confirm Dialog",
            relativeFilePath = "WornHudPanel.kt",
            composableSymbol = "DropHudConfirmDialog",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            rootTag = "drop_hud_confirm_dialog",
            rendersAsDialog = true,
            content = { _ ->
                DropHudConfirmDialog(
                    hudName = "Mesh Body HUD",
                    confirmEnabled = true,
                    confirmTestTag = "drop_hud_confirm",
                    cancelTestTag = "drop_hud_cancel",
                    onConfirm = {},
                    onDismiss = {},
                )
            },
        ),

        // --- Newly added upstream embedded & concrete overlays ---
        ConcreteOverlayEntry(
            surfaceId = "group_bulk_assign_roles_dialog",
            displayName = "Group Bulk Assign Roles Dialog",
            relativeFilePath = "GroupBulkTriageComponents.kt",
            composableSymbol = "BulkAssignRolesDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "group_bulk_assign_roles_dialog",
            rendersAsDialog = true,
            content = { _ ->
                BulkAssignRolesDialog(
                    memberCount = 3,
                    roles = listOf(sampleGroupRole),
                    ownerRoleId = OverlayFixtureFactory.ROOT_FOLDER_ID,
                    effectivePowers = -1L,
                    isConnected = true,
                    onApply = { _, _ -> null },
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "group_bulk_member_safety_confirm_dialog",
            displayName = "Group Bulk Member Safety Confirm Dialog",
            relativeFilePath = "GroupBulkTriageComponents.kt",
            composableSymbol = "BulkMemberSafetyConfirmDialog",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            rootTag = "group_bulk_member_safety_confirm_dialog",
            rendersAsDialog = true,
            content = { _ ->
                BulkMemberSafetyConfirmDialog(
                    actionKind = BulkMemberActionKind.EJECT,
                    groupName = "Ahern Builders Guild",
                    selectedCount = 3,
                    skippedProtectedCount = 1,
                    onConfirm = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "buy_linden_sheet",
            displayName = "Buy Linden Dollars Sheet",
            relativeFilePath = "components/BuyLindenSheet.kt",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            rootTag = "buy_linden_sheet",
            rendersAsDialog = true,
            content = { _ ->
                BuyLindenSheet(
                    activeGrid = Grid.AGNI,
                    currentBalance = 1250,
                    shortfallAmountLinden = 1250,
                    purchaseContextLabel = "Sky Penthouse Parcel",
                    quoteFetcher = { _, amount, _ ->
                        CurrencyQuoteResult.Success(
                            CurrencyQuote(
                                estimatedCostCents = 532,
                                currencyBuy = amount,
                            ),
                        )
                    },
                    quoteDebounceMs = 0L,
                    onPurchaseSuccess = {},
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "system_dialog_offer_sheet",
            displayName = "System Dialog Offer Sheet",
            relativeFilePath = "SystemDialogOfferAndPermissionSheets.kt",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            rootTag = "system_dialog_offer_sheet",
            rendersAsDialog = true,
            shellPolicy = OverlayShellPolicy.WRAPPED_CONTENT_IN_PRODUCTION_SHELL,
            content = { host ->
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                ThemedBottomSheet(
                    onDismissRequest = {},
                    paneTitleText = "System Dialog Offer",
                    sheetState = sheetState,
                ) {
                    OfferSheetContent(
                        host = host,
                        offer = PendingOffer.Lure(
                            id = OverlayFixtureFactory.NOTECARD_ITEM_ID,
                            fromName = "Maya Linden",
                            text = "Join me at Ahern Welcome Hub!",
                            fromAgentId = OverlayFixtureFactory.PARTNER_ID,
                        ),
                        queueSize = 1,
                        isConnected = true,
                        disconnectedMsg = "Connect to respond to offers.",
                        reconnectingNotice = null,
                        onDisconnected = {},
                    )
                }
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "system_dialog_restart_and_alert_sheet",
            displayName = "System Dialog Restart and Alert Sheet",
            relativeFilePath = "SystemDialogRestartAndAlertSheets.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "system_dialog_restart_and_alert_sheet",
            rendersAsDialog = true,
            shellPolicy = OverlayShellPolicy.WRAPPED_CONTENT_IN_PRODUCTION_SHELL,
            content = { _ ->
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                ThemedBottomSheet(
                    onDismissRequest = {},
                    paneTitleText = "Region Restart Notice",
                    sheetState = sheetState,
                ) {
                    SimulatorAlertSheetContent(
                        record = NotificationRecord(
                            id = "fixture_sim_alert_sheet",
                            category = NotificationCategory.ALERTS,
                            kind = NotificationKind.SIMULATOR_ALERT,
                            title = "Region Restart Notice",
                            subtitle = "Ahern Estate",
                            body = "Ahern will restart in 5 minutes for scheduled maintenance.",
                            timestampMs = OverlayFixtureFactory.BASE_EPOCH_MS,
                            modal = true,
                        ),
                        queueSize = 1,
                        onDismiss = {},
                    )
                }
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "region_restart_evacuation_sheet",
            displayName = "Region Restart Evacuation Sheet",
            relativeFilePath = "SystemDialogRestartAndAlertSheets.kt",
            composableSymbol = "RegionRestartEvacuationSheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "region_restart_sheet",
            rendersAsDialog = true,
            shellPolicy = OverlayShellPolicy.WRAPPED_CONTENT_IN_PRODUCTION_SHELL,
            content = { _ ->
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                ThemedBottomSheet(
                    onDismissRequest = {},
                    paneTitleText = "Region Restart Evacuation",
                    sheetState = sheetState,
                ) {
                    RegionRestartEvacuationSheet(
                        record = NotificationRecord(
                            id = "fixture_region_restart_evac",
                            category = NotificationCategory.ALERTS,
                            kind = NotificationKind.SIMULATOR_ALERT,
                            title = "Region Restart",
                            subtitle = "Ahern",
                            body = "Ahern will restart in 5 minutes for scheduled rolling maintenance.",
                            timestampMs = OverlayFixtureFactory.BASE_EPOCH_MS,
                            modal = true,
                            payload = NotificationPayload.RegionRestart(
                                regionName = "Ahern",
                                countdownText = "5 minutes",
                                senderName = "Second Life",
                                serverMessage = "Ahern will restart in 5 minutes for scheduled rolling maintenance.",
                            ),
                        ),
                        restartState = RegionRestartState(
                            regionName = "Ahern",
                            restartAtMs = OverlayFixtureFactory.BASE_EPOCH_MS + 300_000L,
                            rawMessage = "Ahern will restart in 5 minutes for scheduled rolling maintenance.",
                            notificationId = "fixture_region_restart_evac",
                            updatedAtMs = OverlayFixtureFactory.BASE_EPOCH_MS,
                        ),
                        landmarks = listOf(
                            RegionRestartLandmarkOption(
                                itemId = OverlayFixtureFactory.LANDMARK_ITEM_ID,
                                assetId = OverlayFixtureFactory.LANDMARK_ITEM_ID,
                                name = "Ahern Welcome Hub",
                                isFavorite = true,
                            ),
                        ),
                        onTeleportToLandmark = {},
                        onTeleportHome = {},
                        onStay = {},
                        onDismiss = {},
                        nowMsProvider = { OverlayFixtureFactory.BASE_EPOCH_MS },
                    )
                }
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "group_notice_reader_embedded_sheet",
            displayName = "Group Notice Reader Embedded Sheet",
            relativeFilePath = "GroupNoticeCard.kt",
            composableSymbol = "GroupNoticeReaderSheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "group_notice_reader_sheet",
            rendersAsDialog = true,
            content = { host ->
                val scope = rememberCoroutineScope()
                GroupNoticeReaderSheet(
                    notice = OverlayFixtureFactory.sampleGroupNotice(),
                    host = host,
                    exportScope = scope,
                    onDismiss = {},
                    showGroupName = true,
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "merchant_reply_template_manager_sheet",
            displayName = "Merchant Reply Template Manager Sheet",
            relativeFilePath = "ImMerchantReplyTemplates.kt",
            composableSymbol = "MerchantReplyTemplateManagerSheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "merchant_reply_template_manager_sheet",
            rendersAsDialog = true,
            content = { _ ->
                MerchantReplyTemplateManagerSheet(
                    templates = listOf(
                        MerchantReplyTemplate(
                            id = "tpl_redelivery",
                            label = "Redelivery Instructions",
                            body = "Use the redelivery terminal at the Ahern mainstore or reply with your transaction ID.",
                        ),
                        MerchantReplyTemplate(
                            id = "tpl_hours",
                            label = "Support Hours",
                            body = "Support is online daily 09:00 to 18:00 SLT.",
                        ),
                    ),
                    onSaveTemplate = { _, _, _ -> },
                    onDeleteTemplate = {},
                    onMoveTemplate = { _, _ -> },
                    onDismiss = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "tenant_lease_editor_dialog",
            displayName = "Tenant Lease Editor Dialog",
            relativeFilePath = "LandWatchdogLeaseEditors.kt",
            composableSymbol = "TenantLeaseEditorDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "tenant_lease_editor_dialog",
            rendersAsDialog = true,
            content = { _ ->
                TenantLeaseEditorDialog(
                    initial = TenantLeaseRecord(
                        id = "lease_ahern_01",
                        tenantId = OverlayFixtureFactory.PARTNER_ID,
                        tenantName = "Maya Linden",
                        parcelId = OverlayFixtureFactory.PARCEL_ID,
                        parcelName = "Ahern Sky Loft #4",
                        regionName = "Ahern",
                        rentAmountLinden = 750,
                        billingCycleDays = 7,
                        paidThroughUtcMs = OverlayFixtureFactory.BASE_EPOCH_MS + 5 * 86_400_000L,
                        gracePeriodDays = 2,
                        primCap = 250,
                    ),
                    onSave = {},
                    onDismiss = {},
                    zoneId = ZoneOffset.UTC,
                )
            },
        ),
        // --- 12 inline dialogs from InventoryModalsHost.kt (9), GroupsListAndDialogsHost.kt (2), LandmarkDialogs.kt (1) ---
        ConcreteOverlayEntry(
            surfaceId = "inventory_apply_settings_parcel_dialog",
            displayName = "Inventory Apply Settings to Parcel Dialog",
            relativeFilePath = "InventoryModalsHost.kt",
            composableSymbol = "InventoryOrganizeDialogsHost",
            variantId = "apply_settings_parcel",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "inventory_apply_settings_parcel_dialog",
            rendersAsDialog = true,
            content = { host ->
                RenderInventoryInlineDialogFixture(host) {
                    confirmApplySettingsParcel = OverlayFixtureFactory.sampleTextureItem().copy(
                        name = "Ahern Sunset Sky",
                    )
                }
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "inventory_create_folder_dialog",
            displayName = "Inventory Create Folder Dialog",
            relativeFilePath = "InventoryModalsHost.kt",
            composableSymbol = "InventoryOrganizeDialogsHost",
            variantId = "create_folder",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "inventory_create_folder_dialog",
            rendersAsDialog = true,
            content = { host ->
                RenderInventoryInlineDialogFixture(host) {
                    createFolderParentId = OverlayFixtureFactory.ROOT_FOLDER_ID
                    newFolderName = "Weekend Outfits"
                }
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "inventory_rename_target_dialog",
            displayName = "Inventory Rename Target Dialog",
            relativeFilePath = "InventoryModalsHost.kt",
            composableSymbol = "InventoryOrganizeDialogsHost",
            variantId = "rename_target",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "inventory_rename_target_dialog",
            rendersAsDialog = true,
            content = { host ->
                RenderInventoryInlineDialogFixture(host) {
                    renamingTarget = InventoryTarget.Item(OverlayFixtureFactory.sampleLandmarkItem())
                }
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "inventory_permanent_delete_dialog",
            displayName = "Inventory Permanent Delete Dialog",
            relativeFilePath = "InventoryModalsHost.kt",
            composableSymbol = "InventoryOrganizeDialogsHost",
            variantId = "permanent_delete",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "inventory_permanent_delete_dialog",
            rendersAsDialog = true,
            content = { host ->
                RenderInventoryInlineDialogFixture(host) {
                    confirmPermanentDelete = InventoryTarget.Item(OverlayFixtureFactory.sampleNotecardItem())
                }
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "inventory_empty_trash_dialog",
            displayName = "Inventory Empty Trash Dialog",
            relativeFilePath = "InventoryModalsHost.kt",
            composableSymbol = "InventoryOrganizeDialogsHost",
            variantId = "empty_trash",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "inventory_empty_trash_dialog",
            rendersAsDialog = true,
            content = { host ->
                RenderInventoryInlineDialogFixture(host) {
                    confirmEmptyTrash = true
                }
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "inventory_empty_lost_and_found_dialog",
            displayName = "Inventory Empty Lost and Found Dialog",
            relativeFilePath = "InventoryModalsHost.kt",
            composableSymbol = "InventoryOrganizeDialogsHost",
            variantId = "empty_lost_and_found",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "inventory_empty_lost_and_found_dialog",
            rendersAsDialog = true,
            content = { host ->
                RenderInventoryInlineDialogFixture(host) {
                    confirmEmptyLostAndFound = true
                }
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "inventory_notecard_edit_load_dialog",
            displayName = "Inventory Notecard Edit Load Dialog",
            relativeFilePath = "InventoryModalsHost.kt",
            composableSymbol = "InventoryPreviewAndEditorModalsHost",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "inventory_notecard_edit_load_modal",
            rendersAsDialog = true,
            content = { host ->
                RenderInventoryInlineDialogFixture(host) {
                    editingNotecardItem = OverlayFixtureFactory.sampleNotecardItem()
                    editingNotecardLoading = false
                    editingNotecardError = "Unable to fetch notecard asset from region."
                }
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "inventory_create_folder_from_selection_dialog",
            displayName = "Inventory Create Folder From Selection Dialog",
            relativeFilePath = "InventoryModalsHost.kt",
            composableSymbol = "InventoryCreateFolderFromSelectionDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "inventory_create_folder_from_selection_dialog",
            rendersAsDialog = true,
            content = { _ ->
                InventoryCreateFolderFromSelectionDialog(
                    parentName = "My Inventory",
                    selectedCount = 3,
                    folderName = "Curated Set",
                    onFolderNameChange = {},
                    onDismiss = {},
                    onConfirm = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "inventory_ungroup_folder_dialog",
            displayName = "Inventory Ungroup Folder Dialog",
            relativeFilePath = "InventoryModalsHost.kt",
            composableSymbol = "InventoryUngroupFolderDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "inventory_ungroup_folder_dialog",
            rendersAsDialog = true,
            content = { _ ->
                InventoryUngroupFolderDialog(
                    folderName = "Temporary Unpack",
                    parentName = "Objects",
                    onDismiss = {},
                    onConfirm = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "group_leave_confirm_dialog",
            displayName = "Group Leave Confirm Dialog",
            relativeFilePath = "GroupsListAndDialogsHost.kt",
            composableSymbol = "GroupsDialogsHost",
            variantId = "confirm_leave",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "group_leave_confirm_dialog",
            rendersAsDialog = true,
            content = { host ->
                val scope = rememberCoroutineScope()
                val modals = remember {
                    GroupsModalState().apply {
                        confirmLeave = sampleGroupInfo
                    }
                }
                GroupsDialogsHost(
                    host = host,
                    profiles = emptyMap(),
                    rolesMap = emptyMap(),
                    roleMembersMap = emptyMap(),
                    membersMap = emptyMap(),
                    knownNames = emptyMap(),
                    isConnected = true,
                    disconnectedMsg = "Connect to manage groups.",
                    uiScope = scope,
                    modals = modals,
                    onClearSelectedGroup = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "group_eject_member_confirm_dialog",
            displayName = "Group Eject Member Confirm Dialog",
            relativeFilePath = "GroupsListAndDialogsHost.kt",
            composableSymbol = "GroupsDialogsHost",
            variantId = "confirm_eject",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "group_eject_member_confirm_dialog",
            rendersAsDialog = true,
            content = { host ->
                val scope = rememberCoroutineScope()
                val modals = remember {
                    GroupsModalState().apply {
                        confirmEject = sampleGroupInfo to sampleGroupMember
                    }
                }
                GroupsDialogsHost(
                    host = host,
                    profiles = emptyMap(),
                    rolesMap = emptyMap(),
                    roleMembersMap = emptyMap(),
                    membersMap = emptyMap(),
                    knownNames = mapOf(OverlayFixtureFactory.PARTNER_ID to "Maya Linden"),
                    isConnected = true,
                    disconnectedMsg = "Connect to manage groups.",
                    uiScope = scope,
                    modals = modals,
                    onClearSelectedGroup = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "landmark_delete_confirm_dialog",
            displayName = "Landmark Delete Confirm Dialog",
            relativeFilePath = "LandmarkDialogs.kt",
            composableSymbol = "LandmarkDialogsHost",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "landmark_delete_confirm_dialog",
            rendersAsDialog = true,
            content = { host ->
                val landmark = OverlayFixtureFactory.sampleLandmarkItem()
                val state = remember {
                    LandmarkDialogsState().apply {
                        landmarkToDelete = landmark to landmark
                    }
                }
                LandmarkDialogsHost(
                    host = host,
                    state = state,
                    isConnected = true,
                    hasTrashFolder = true,
                    disconnectedMsg = "Connect to manage landmarks.",
                    testTags = LandmarkDialogTestTags.Places,
                    onStatus = { _, _ -> },
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "export_resident_vault_sheet",
            displayName = "Export Resident Vault Sheet",
            relativeFilePath = "ResidentVaultBackupSheets.kt",
            composableSymbol = "ExportResidentVaultSheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "settings_backup_export_sheet",
            rendersAsDialog = true,
            content = { _ ->
                ExportResidentVaultSheet(
                    snapshotCounts = mapOf(
                        SettingsCategory.APPEARANCE_UI to 8,
                        SettingsCategory.GRAPHICS_PHOTOTOOLS to 12,
                    ),
                    storeGroupBytes = mapOf(
                        ResidentStoreGroup.CHAT_SOCIAL to 48_128L,
                        ResidentStoreGroup.WARDROBE_INVENTORY to 131_072L,
                    ),
                    selectedCategories = setOf(SettingsCategory.APPEARANCE_UI, SettingsCategory.GRAPHICS_PHOTOTOOLS),
                    onSelectedCategoriesChange = {},
                    selectedStoreGroups = setOf(ResidentStoreGroup.CHAT_SOCIAL),
                    onSelectedStoreGroupsChange = {},
                    buttonShape = LocalLinkpointLook.current.buttonShape,
                    onDismiss = {},
                    onExportVault = { _, _, _ -> },
                    onExportPlaintextJson = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "unlock_resident_vault_sheet",
            displayName = "Unlock Resident Vault Sheet",
            relativeFilePath = "ResidentVaultBackupSheets.kt",
            composableSymbol = "UnlockResidentVaultSheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "settings_backup_vault_unlock_sheet",
            rendersAsDialog = true,
            content = { _ ->
                UnlockResidentVaultSheet(
                    unlockError = null,
                    unlocking = false,
                    buttonShape = LocalLinkpointLook.current.buttonShape,
                    onDismiss = {},
                    onUnlock = {},
                )
            },
        ),
        ConcreteOverlayEntry(
            surfaceId = "restore_resident_vault_sheet",
            displayName = "Restore Resident Vault Sheet",
            relativeFilePath = "ResidentVaultBackupSheets.kt",
            composableSymbol = "RestoreResidentVaultSheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "settings_backup_restore_preview_sheet",
            rendersAsDialog = true,
            content = { _ ->
                RestoreResidentVaultSheet(
                    preview = ResidentVaultPreview(
                        exportedAtUtc = "2027-01-01T10:00:00Z",
                        appVersion = "1.0.0",
                        settingsDocument = null,
                        storeGroups = mapOf(
                            ResidentStoreGroup.CHAT_SOCIAL to ResidentStoreGroupSummary(
                                group = ResidentStoreGroup.CHAT_SOCIAL,
                                fileCount = 4,
                                totalBytes = 48_128L,
                            ),
                            ResidentStoreGroup.WARDROBE_INVENTORY to ResidentStoreGroupSummary(
                                group = ResidentStoreGroup.WARDROBE_INVENTORY,
                                fileCount = 2,
                                totalBytes = 131_072L,
                            ),
                        ),
                    ),
                    selectedCategories = emptySet(),
                    onSelectedCategoriesChange = {},
                    selectedStoreGroups = setOf(ResidentStoreGroup.CHAT_SOCIAL),
                    onSelectedStoreGroupsChange = {},
                    restoring = false,
                    buttonShape = LocalLinkpointLook.current.buttonShape,
                    onDismiss = {},
                    onConfirmRestore = {},
                )
            },
        ),
    )
}
