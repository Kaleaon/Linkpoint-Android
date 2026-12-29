package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.media.RingtoneManager
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import app.linkpoint.core.audio.MediaFilterSnapshot
import app.linkpoint.core.cache.GridCacheSummary
import app.linkpoint.core.chat.AutoReplaceList
import app.linkpoint.core.chat.LanguagePackDownloadState
import app.linkpoint.core.inventory.MarketplaceListingStatus
import app.linkpoint.core.mcp.AutomationRule
import app.linkpoint.core.mcp.AutomationTriggerType
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineIcon
import app.linkpoint.core.mcp.QuickRoutineStep
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.AttachConflictPreview
import app.linkpoint.core.model.AttachmentBodyRegion
import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.AttachmentSlotOccupancy
import app.linkpoint.core.model.AvatarClassifiedDetail
import app.linkpoint.core.model.AvatarGroupEntry
import app.linkpoint.core.model.AvatarName
import app.linkpoint.core.model.DetectedRentalSignal
import app.linkpoint.core.model.EventDirectoryInfo
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupMember
import app.linkpoint.core.model.GroupPowers
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.GroupRoleData
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.OccupiedAttachmentEntry
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.RentalDetectionSource
import app.linkpoint.core.model.RentalNoticeKind
import app.linkpoint.core.model.TeleportHistoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.DiagnosticError
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.RecoveryErrorCode
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.SavedLookPreset
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WearableTextureSlotSpec
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.core.tools.GestureStep
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.CrossGridHopStopPrompt
import app.linkpoint.viewer.PendingChatCommand
import app.linkpoint.viewer.PendingObjectImInfo
import app.linkpoint.viewer.PendingRoutineTrigger
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.WishlistDemoLinkCandidate
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.chat.PendingModelDownloadPrompt
import app.linkpoint.viewer.data.DebugSettingEntry
import app.linkpoint.viewer.data.GestureSoundboardPack
import app.linkpoint.viewer.data.GestureTileStyle
import app.linkpoint.viewer.data.OfflineInventoryItem
import app.linkpoint.viewer.data.PrefValueType
import app.linkpoint.viewer.data.QuickPrefsPinnedControl
import app.linkpoint.viewer.data.RentLeaseRecord
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.ShoppingWishlistItem
import app.linkpoint.viewer.data.TypedPrefValue
import app.linkpoint.viewer.input.GamepadButtonCatalog
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.theme.CustomThemeJsonCodec
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.BlockKeypadDialog
import app.linkpoint.viewer.ui.components.ConfirmDiscardChangesDialog
import app.linkpoint.viewer.ui.components.SliderNumericEntryDialog
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.qr.GroupPassSheet
import app.linkpoint.viewer.ui.qr.QrPhotoPickerFallbackDialog
import app.linkpoint.viewer.ui.qr.ScannedLocalRegionConfirmDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.ZoneOffset
import java.util.UUID

private const val DETERMINISTIC_EPOCH_MS = 1_750_000_000_000L
private val FIXTURE_EXPERIENCE_ID: UUID = UUID.fromString("12345678-1234-4321-8765-1234567890ab")

private fun fixtureBuildBackend(
    host: ViewerHost,
): BuildMutationBackend = LiveSessionBuildBackend(
    session = host.session,
    disconnectedMessage = "Disconnected in preview",
    legacyMaterialFetcher = host.legacyMaterials,
    taskPermissionError = { "Object cannot be modified in preview" },
    formatPathfindingError = { "Pathfinding update unavailable in preview" },
)

private fun fixtureSimObject(): SimObject = SimObject(
    localId = 1001L,
    fullId = OverlayFixtureFactory.OBJECT_ID,
)

private fun fixtureInventoryItem(
    name: String = "Ahern Lantern",
    assetType: Int = 6,
    copyable: Boolean = true,
): InventoryItem = InventoryItem(
    id = OverlayFixtureFactory.TEXTURE_ITEM_ID,
    parentId = OverlayFixtureFactory.ROOT_FOLDER_ID,
    name = name,
    description = "Deterministic preview inventory item",
    assetType = assetType,
    invType = assetType,
    assetId = OverlayFixtureFactory.TEXTURE_ITEM_ID,
    ownerMask = if (copyable) 0x7FFF_FFFFL else 0x0000_2000L,
    nextOwnerMask = 0x0000_8000L,
)

private fun fixtureInventoryFolder(): InventoryFolder = InventoryFolder(
    id = OverlayFixtureFactory.OUTFIT_FOLDER_ID,
    parentId = OverlayFixtureFactory.ROOT_FOLDER_ID,
    name = "Festival Outfits",
    typeDefault = -1,
    version = 1,
)

private fun fixtureGroupInfo(): GroupInfo = GroupInfo(
    id = OverlayFixtureFactory.GROUP_ID,
    name = "Ahern Builders Collective",
    acceptNotices = true,
    powers = GroupPowers.MEMBER_INVITE or GroupPowers.ROLE_ASSIGN_MEMBER,
)

private fun fixtureGroupRole(): GroupRoleData = GroupRoleData(
    roleId = UUID.fromString("00000000-0000-0000-0000-000000000777"),
    name = "Builders",
    title = "Builder",
    description = "Can rez and manage plaza props",
    powers = GroupPowers.MEMBER_INVITE or GroupPowers.ROLE_ASSIGN_MEMBER,
    memberCount = 12,
)

private fun fixtureGroupProfile(): GroupProfile = GroupProfile(
    groupId = OverlayFixtureFactory.GROUP_ID,
    name = "Ahern Builders Collective",
    charter = "Community builders collaborating across Ahern Plaza.",
    memberTitle = "Builder",
    founderId = OverlayFixtureFactory.PARTNER_ID,
    insigniaId = OverlayFixtureFactory.TEXTURE_ITEM_ID,
    membershipFee = 25,
    openEnrollment = true,
    memberCount = 48,
    roleCount = 4,
)

private fun fixtureQuickRoutine(): QuickRoutine = QuickRoutine(
    id = "routine-ahern-club",
    name = "Evening Club Mode",
    summary = "Switch outfit and teleport to Ahern Plaza",
    icon = QuickRoutineIcon.MUSIC_NOTE,
    steps = listOf(
        QuickRoutineStep(
            label = "Teleport: Home",
            toolName = "teleport_history",
        ),
    ),
)

private fun fixturePendingThumbnailUpload(): PendingThumbnailUpload = PendingThumbnailUpload(
    previewBitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888),
    j2cBytes = ByteArray(16) { it.toByte() },
    quote = AssetUploadQuote(
        assetType = "texture",
        inventoryType = "texture",
        assetTypeCode = 0,
        invTypeCode = 0,
        folderId = OverlayFixtureFactory.ROOT_FOLDER_ID,
        name = "Festival Thumbnail",
        description = "Thumbnail preview",
        nextOwnerMask = 0x0000_8000,
        uploaderUrl = "https://example.invalid/upload",
        uploadPrice = 10,
    ),
)

private fun fixtureInventoryBulkDialogsContext(
    host: ViewerHost,
    context: android.content.Context,
    scope: kotlinx.coroutines.CoroutineScope,
    snack: SnackbarHostState,
    configureUiState: InventoryUiState.() -> Unit,
): InventoryBulkDialogsContext {
    val item = fixtureInventoryItem(name = "No-Copy Lamp", copyable = false)
    val folder = fixtureInventoryFolder()
    val inv = InventoryState(
        rootId = OverlayFixtureFactory.ROOT_FOLDER_ID,
        folders = mapOf(
            OverlayFixtureFactory.ROOT_FOLDER_ID to InventoryFolder(
                id = OverlayFixtureFactory.ROOT_FOLDER_ID,
                parentId = UUID(0L, 0L),
                name = "My Inventory",
                typeDefault = 8,
                version = 1,
            ),
            folder.id to folder,
        ),
        items = mapOf(OverlayFixtureFactory.ROOT_FOLDER_ID to listOf(item)),
    )
    val uiState = InventoryUiState(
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
    ).apply(configureUiState)
    return InventoryBulkDialogsContext(
        host = host,
        ctx = context,
        uiState = uiState,
        inv = inv,
        uiScope = scope,
        snack = snack,
        selectedTargets = listOf(InventoryTarget.Item(item), InventoryTarget.Folder(folder)),
        bulkCaps = InventoryBulkCapabilities(
            selectedCount = 2,
            canMove = true,
            canCreateFolderFromSelection = true,
            canMoveToTrash = true,
            canRestoreFromTrash = true,
            canRestoreToLastPosition = true,
            requiresNoCopyRestoreGuard = true,
            canDeletePermanently = true,
            canWearOrAdd = true,
            canDetach = true,
            canShare = true,
            canEditPermissions = true,
        ),
        mutationGate = InventoryMutationGateState(
            isConnected = true,
            isBusy = false,
        ),
        bulkVerbMoving = "Moving",
        bulkVerbDeleting = "Deleting",
        bulkVerbPurging = "Purging",
        bulkVerbSharing = "Sharing",
        bulkVerbRestoring = "Restoring",
        bulkPastMoved = "Moved",
        bulkPastTrashed = "Moved to Trash",
        bulkPastDeleted = "Deleted",
        bulkPastShared = "Shared",
        bulkPastRestored = "Restored",
        runBulkOperation = { _, _, _, _, _ -> },
        runReversibleBulkOperation = { _, _, _, _, _, _ -> },
    )
}

@Suppress("UNCHECKED_CAST")
private fun seedActiveRecoveryError(host: ViewerHost) {
    val field = host.errorRecoveryManager.javaClass.getDeclaredField("_activeError")
    field.isAccessible = true
    val flow = field.get(host.errorRecoveryManager) as MutableStateFlow<DiagnosticError?>
    flow.value = DiagnosticError(
        code = "SIM_TIMEOUT",
        category = "NETWORK",
        message = "Simulator handshake timed out after 3 retries.",
        attempts = 3,
        timestamp = "2026-01-15T12:00:00Z",
        details = mapOf("region" to "Ahern"),
        maxRetries = 3,
        errorCode = RecoveryErrorCode.RetriesExhausted(3),
    )
}

/**
 * Registers all standalone modal composables discovered across arbitrary `.kt` files,
 * secondary modals inside multi-modal singular overlay files, and user-facing modals
 * migrated out of `EMBEDDED_OVERLAY_HELPER_ALLOWLIST`.
 */
@Suppress("LongMethod")
internal fun buildAdditionalConcreteOverlayEntries(): List<ConcreteOverlayEntry> = listOf(
    ConcreteOverlayEntry(
        surfaceId = "appearance_texture_picker_dialog",
        displayName = "Appearance Texture Picker Dialog",
        relativeFilePath = "AppearanceEditorSupport.kt",
        composableSymbol = "AppearanceTexturePickerDialog",
        archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
        rendersAsDialog = true,
        content = { host ->
            AppearanceTexturePickerDialog(
                host = host,
                activeTextureSlot = WearableTextureSlotSpec(
                    teIndex = 8,
                    wearableType = WearableType.SHIRT,
                    label = "Upper Fabric",
                ),
                canEditTextures = true,
                manualTextureUuid = OverlayFixtureFactory.TEXTURE_ITEM_ID.toString(),
                onManualTextureUuidChange = {},
                inventoryTextures = listOf(fixtureInventoryItem(name = "Silk Fabric", assetType = 0)),
                onApplyTexture = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "area_search_bulk_confirm_dialog",
        displayName = "Area Search Bulk Confirm Dialog",
        relativeFilePath = "AreaSearchResultRow.kt",
        composableSymbol = "AreaSearchBulkConfirmDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            AreaSearchBulkConfirmDialog(
                pending = PendingAreaSearchBulkAction(
                    action = AreaSearchBulkAction.RETURN,
                    targets = listOf(
                        AreaSearchItem(
                            localId = 1001L,
                            fullId = OverlayFixtureFactory.OBJECT_ID,
                            name = "Plaza Kiosk",
                            hoverText = null,
                            ownerName = "Jane Linden",
                            isAvatar = false,
                            isAttachment = false,
                            isScripted = true,
                            isLight = false,
                            worldPos = Vec3(128f, 128f, 25f),
                            distanceMeters = 6.5f,
                            description = "Info kiosk",
                            creatorName = "Jane Linden",
                            groupName = "Ahern Builders",
                        ),
                    ),
                ),
                onConfirm = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "body_shape_studio_sheet",
        displayName = "Body Shape Studio Sheet",
        relativeFilePath = "BodyShapeStudio.kt",
        composableSymbol = "BodyShapeStudioSheet",
        archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
        rendersAsDialog = false,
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
        rendersAsDialog = true,
        content = { host ->
            BuildStudioGridOptionsDialog(
                host = host,
                settings = BuildGridSettings(snapEnabled = true),
                onDismiss = {},
                onSave = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "assign_gamepad_button_dialog",
        displayName = "Assign Gamepad Button Dialog",
        relativeFilePath = "ControllerMappingDiagram.kt",
        composableSymbol = "AssignGamepadButtonDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            AssignGamepadButtonDialog(
                buttonSpec = GamepadButtonCatalog.ALL_BUTTONS.first(),
                config = InputConfig(),
                onBindAction = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "desktop_modal_overlay_dialog",
        displayName = "Desktop Modal Overlay Dialog",
        relativeFilePath = "DesktopFloatersHost.kt",
        composableSymbol = "DesktopModalOverlayDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            DesktopModalOverlayDialog(
                title = "Desktop Floater Inspector",
                onDismissRequest = {},
            ) {
                Text("Deterministic desktop modal overlay preview.")
            }
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "grid_search_classified_detail_dialog",
        displayName = "Grid Search Classified Detail Dialog",
        relativeFilePath = "GridSearchCardMetadata.kt",
        composableSymbol = "GridSearchClassifiedDetailDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            GridSearchClassifiedDetailDialog(
                detail = AvatarClassifiedDetail(
                    classifiedId = OverlayFixtureFactory.TEXTURE_ITEM_ID,
                    creatorId = OverlayFixtureFactory.PARTNER_ID,
                    creationDate = 1_750_000_000L,
                    expirationDate = 1_755_000_000L,
                    category = 1,
                    name = "Ahern Sky Galleries",
                    description = "Curated photography and sculpture exhibitions.",
                    parcelId = OverlayFixtureFactory.PARCEL_ID,
                    parentEstate = 1L,
                    snapshotId = OverlayFixtureFactory.TEXTURE_ITEM_ID,
                    simName = "Ahern",
                    posGlobalX = 256128.0,
                    posGlobalY = 256128.0,
                    posGlobalZ = 25.0,
                    parcelName = "Ahern Plaza",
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
        surfaceId = "cross_grid_hop_stop_confirm_dialog",
        displayName = "Cross Grid Hop Stop Confirm Dialog",
        relativeFilePath = "HopItineraryHudPill.kt",
        composableSymbol = "CrossGridHopStopConfirmDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            CrossGridHopStopConfirmDialog(
                prompt = CrossGridHopStopPrompt(
                    itineraryId = "hop-tour-1",
                    stop = HopItineraryStop(
                        id = "stop-1",
                        title = "OSGrid Welcome Plaza",
                        regionName = "Wright Plaza",
                        gridScope = "hg.osgrid.org:80",
                    ),
                    stopGridScope = "hg.osgrid.org:80",
                    activeGridScope = "agni.lindenlab.com",
                ),
                onConfirm = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "lsl_experience_profile_sheet",
        displayName = "LSL Experience Profile Sheet",
        relativeFilePath = "LslScriptEditorExperienceStrip.kt",
        composableSymbol = "LslExperienceProfileSheet",
        archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
        rendersAsDialog = true,
        content = { host ->
            LslExperienceProfileSheet(
                host = host,
                experienceId = FIXTURE_EXPERIENCE_ID,
                state = LslScriptExperienceState(
                    capabilitiesAvailable = true,
                    metadataLoaded = true,
                    initialExperienceId = FIXTURE_EXPERIENCE_ID,
                    useExperience = true,
                ),
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "marketplace_confirm_status_dialog",
        displayName = "Marketplace Confirm Status Dialog",
        relativeFilePath = "MarketplaceListingsView.kt",
        composableSymbol = "MarketplaceConfirmStatusDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            MarketplaceConfirmStatusDialog(
                row = MarketplaceListingRow(
                    folderId = OverlayFixtureFactory.OUTFIT_FOLDER_ID,
                    folderName = "Cyberpunk Jacket Box",
                    listingId = 40219,
                    versionFolderId = OverlayFixtureFactory.TEXTURE_ITEM_ID,
                    versionFolderCount = 1,
                    stockFolderId = null,
                    localStockCount = 10,
                    slmStockCount = 10,
                    status = MarketplaceListingStatus.INACTIVE,
                    editUrl = "https://marketplace.secondlife.com/merchants/1/store/products/40219/edit",
                ),
                listingId = 40219,
                activate = true,
                busy = false,
                onDismiss = {},
                onConfirm = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "marketplace_associate_listing_dialog",
        displayName = "Marketplace Associate Listing Dialog",
        relativeFilePath = "MarketplaceListingsView.kt",
        composableSymbol = "MarketplaceAssociateListingDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            MarketplaceAssociateListingDialog(
                row = MarketplaceListingRow(
                    folderId = OverlayFixtureFactory.OUTFIT_FOLDER_ID,
                    folderName = "Cyberpunk Jacket Box",
                    listingId = null,
                    versionFolderId = OverlayFixtureFactory.TEXTURE_ITEM_ID,
                    versionFolderCount = 1,
                    stockFolderId = null,
                    localStockCount = 5,
                    slmStockCount = null,
                    status = MarketplaceListingStatus.UNASSOCIATED,
                    editUrl = null,
                ),
                busy = false,
                onDismiss = {},
                onConfirm = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "runtime_permission_recovery_dialog",
        displayName = "Runtime Permission Recovery Dialog",
        relativeFilePath = "MicrophonePermissionController.kt",
        composableSymbol = "RuntimePermissionRecoveryDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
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
        rendersAsDialog = true,
        content = { _ ->
            OfflineLslScriptEditorModal(
                scriptName = "plaza_greeter.lsl",
                initialSource = "default { state_entry() { llSay(0, \"Welcome to Ahern\"); } }",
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
        archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            OfflineNotecardEditorModal(
                notecardName = "Exhibit Notes",
                initialBody = "Open daily at Ahern Plaza.",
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
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            OfflineBuildStudioDiscardEditsDialog(
                onConfirm = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "quick_prefs_edit_pinned_dialog",
        displayName = "Quick Prefs Edit Pinned Dialog",
        relativeFilePath = "QuickPrefsEditMode.kt",
        composableSymbol = "QuickPrefsEditPinnedDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            val entry = QuickPrefsCatalog.entries.first()
            QuickPrefsEditPinnedDialog(
                pinned = QuickPrefsPinnedControl(
                    id = "pin-1",
                    prefKey = entry.prefKey,
                ),
                entry = entry,
                onDismiss = {},
                onSave = { _, _, _, _ -> },
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "quick_prefs_reset_layout_dialog",
        displayName = "Quick Prefs Reset Layout Dialog",
        relativeFilePath = "QuickPrefsEditMode.kt",
        composableSymbol = "QuickPrefsResetLayoutDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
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
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            QuickPrefsAddSettingSheet(
                pinnedPrefKeys = setOf(QuickPrefsCatalog.entries.first().prefKey),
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
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            RlvaInventoryLockedModalDialog(
                host = host,
                title = "Inventory Locked",
                testTag = "rlva_inventory_locked_modal_dialog",
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "rlva_texture_view_locked_modal_dialog",
        displayName = "RLVa Texture View Locked Modal Dialog",
        relativeFilePath = "RlvaInventoryGuard.kt",
        composableSymbol = "RlvaTextureViewLockedModalDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            RlvaTextureViewLockedModalDialog(
                host = host,
                title = "Texture View Locked",
                testTag = "rlva_texture_view_locked_modal_dialog",
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "rlva_locked_modal_dialog",
        displayName = "RLVa Locked Modal Dialog",
        relativeFilePath = "RlvaInventoryGuard.kt",
        composableSymbol = "RlvaLockedModalDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            RlvaLockedModalDialog(
                host = host,
                title = "RLVa Restriction Active",
                message = "Action temporarily restricted by an active RLVa relay.",
                testTag = "rlva_locked_modal_dialog",
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "uri_chat_command_confirm_dialog",
        displayName = "URI Chat Command Confirm Dialog",
        relativeFilePath = "RootModalAndOverlayHosts.kt",
        composableSymbol = "UriChatCommandConfirmDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        setup = { app ->
            OverlayFixtureFactory.seedBaseHost(app)
            app.host.pendingChatCommandPrompt.value = PendingChatCommand(
                channel = 42,
                message = "activate beacon",
            )
        },
        content = { host ->
            UriChatCommandConfirmDialog(host = host)
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "uri_routine_trigger_confirm_dialog",
        displayName = "URI Routine Trigger Confirm Dialog",
        relativeFilePath = "RootModalAndOverlayHosts.kt",
        composableSymbol = "UriRoutineTriggerConfirmDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        setup = { app ->
            OverlayFixtureFactory.seedBaseHost(app)
            app.host.pendingRoutineTrigger.value = PendingRoutineTrigger(
                routineId = "routine-ahern-club",
                routineName = "Evening Club Mode",
                routineSummary = "Switch outfit and teleport to Ahern Plaza",
                stepSummaries = listOf("Switch outfit: Club Neon", "Teleport: Ahern"),
            )
        },
        content = { host ->
            UriRoutineTriggerConfirmDialog(host = host)
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "external_local_region_pairing_dialog",
        displayName = "External Local Region Pairing Dialog",
        relativeFilePath = "RootModalAndOverlayHosts.kt",
        composableSymbol = "ExternalLocalRegionPairingDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        setup = { app ->
            OverlayFixtureFactory.seedBaseHost(app)
            app.host.pendingLocalRegionPairing.value = PairingPayload.LocalRegion(
                loginUrl = "https://192.168.1.42:9000/",
                inviteCode = "AHERN-42",
                label = "Studio Sandbox",
            )
        },
        content = { host ->
            ExternalLocalRegionPairingDialog(host = host)
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "cross_grid_reminder_teleport_confirm_dialog",
        displayName = "Cross Grid Reminder Teleport Confirm Dialog",
        relativeFilePath = "RootModalAndOverlayHosts.kt",
        composableSymbol = "CrossGridReminderTeleportConfirmDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        setup = { app ->
            OverlayFixtureFactory.seedBaseHost(app)
            app.host.pendingCrossGridReminderTeleport.value = ViewerHost.CrossGridReminderTeleportPrompt(
                slurl = "hop://hg.osgrid.org:80/Wright%20Plaza/128/128/25",
                reminderGridScope = "hg.osgrid.org:80",
                activeGridScope = "agni.lindenlab.com",
                reminderId = "reminder-1",
            )
        },
        content = { host ->
            CrossGridReminderTeleportConfirmDialog(host = host)
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "uri_inspector_loading_dialog",
        displayName = "URI Inspector Loading Dialog",
        relativeFilePath = "UriInspectorScaffolds.kt",
        composableSymbol = "UriInspectorLoadingDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            UriInspectorLoadingDialog(
                title = "Group Inspector",
                loadingMessage = "Loading group details…",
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
        rendersAsDialog = true,
        content = { _ ->
            UriInspectorErrorDialog(
                title = "Group Inspector",
                message = "Could not load group details.",
                fallbackMessage = "Unavailable",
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
        rendersAsDialog = true,
        content = { _ ->
            UriInspectorLoadingSheet(
                title = "Experience Inspector",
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
        rendersAsDialog = true,
        content = { _ ->
            UriInspectorErrorSheet(
                title = "Experience Inspector",
                message = "Experience profile not found.",
                fallbackMessage = "Unavailable",
                onRetry = {},
                onDismiss = {},
                sheetTestTag = "uri_inspector_error_sheet",
                retryTestTag = "uri_inspector_error_sheet_retry",
                closeTestTag = "uri_inspector_error_sheet_close",
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "dance_sync_invite_nearby_dialog",
        displayName = "Dance Sync Invite Nearby Dialog",
        relativeFilePath = "WorldAoDanceDeckPane.kt",
        composableSymbol = "DanceSyncInviteNearbyDialog",
        archetype = OverlayArchetype.WORLD_HUD_DRAWER,
        rendersAsDialog = true,
        content = { _ ->
            DanceSyncInviteNearbyDialog(
                nearbyAvatars = listOf(
                    NearbyAvatar(
                        id = OverlayFixtureFactory.PARTNER_ID,
                        name = "Jane Linden",
                        x = 128,
                        y = 130,
                        z = 25,
                        distance = 4.2,
                    ),
                ),
                selfId = UUID.fromString("00000000-0000-0000-0000-000000000001"),
                alreadyJoinedIds = emptySet(),
                onInvite = { _, _ -> },
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "world_map_controls_sheet",
        displayName = "World Map Controls Sheet",
        relativeFilePath = "WorldMapCanvasAndTiles.kt",
        composableSymbol = "WorldMapControlsSheet",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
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
        surfaceId = "slider_numeric_entry_dialog",
        displayName = "Slider Numeric Entry Dialog",
        relativeFilePath = "components/AccessiblePrecisionSliders.kt",
        composableSymbol = "SliderNumericEntryDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            SliderNumericEntryDialog(
                label = "Draw Distance (m)",
                currentValue = 128f,
                valueRange = 32f..512f,
                inputScale = 1f,
                worldInput = null,
                testTagPrefix = "slider_numeric_entry",
                onDismiss = {},
                onConfirm = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "block_keypad_dialog",
        displayName = "Block Keypad Dialog",
        relativeFilePath = "components/BlockKeypad.kt",
        composableSymbol = "BlockKeypadDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            BlockKeypadDialog(
                title = "Enter Amount",
                subtitle = "Pay Ahern Plaza Kiosk",
                initialValue = 250,
                onConfirm = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "themed_alert_dialog",
        displayName = "Themed Alert Dialog",
        relativeFilePath = "components/ThemedDialogsAndMenus.kt",
        composableSymbol = "ThemedAlertDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            ThemedAlertDialog(
                onDismissRequest = {},
                title = { Text("Confirm Viewer Action") },
                text = { Text("Apply the selected preset to your current session.") },
                dismissButton = {
                    ThemedButton(onClick = {}, variant = ThemedButtonVariant.OUTLINED) {
                        Text("Cancel")
                    }
                },
                confirmButton = {
                    ThemedButton(onClick = {}, variant = ThemedButtonVariant.PRIMARY) {
                        Text("Confirm")
                    }
                },
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "qr_photo_picker_fallback_dialog",
        displayName = "QR Photo Picker Fallback Dialog",
        relativeFilePath = "qr/QrCodeScanner.kt",
        composableSymbol = "QrPhotoPickerFallbackDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            QrPhotoPickerFallbackDialog(
                onDismiss = {},
                onChooseImage = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "change_thumbnail_source_chooser_dialog",
        displayName = "Change Thumbnail Source Chooser Dialog",
        relativeFilePath = "ChangeThumbnailSheet.kt",
        composableSymbol = "ChangeThumbnailSourceChooserDialog",
        archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            ChangeThumbnailSourceChooserDialog(
                onDismiss = {},
                onCaptureViewport = {},
                onChooseDevicePhoto = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "change_thumbnail_fee_confirm_dialog",
        displayName = "Change Thumbnail Fee Confirm Dialog",
        relativeFilePath = "ChangeThumbnailSheet.kt",
        composableSymbol = "ChangeThumbnailFeeConfirmDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            ChangeThumbnailFeeConfirmDialog(
                targetName = "Festival Outfit",
                upload = remember { fixturePendingThumbnailUpload() },
                balanceLinden = 2500,
                busy = false,
                onDismiss = {},
                onConfirm = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "eep_save_to_inventory_dialog",
        displayName = "EEP Save To Inventory Dialog",
        relativeFilePath = "EepEditorDialog.kt",
        composableSymbol = "EepSaveToInventoryDialog",
        archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
        rendersAsDialog = true,
        content = { host ->
            EepSaveToInventoryDialog(
                host = host,
                assetName = "Golden Hour Sky",
                onAssetNameChange = {},
                saveTargetIndex = 0,
                onSelectSaveTarget = {},
                working = false,
                onDismiss = {},
                onConfirmSave = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "ready_kit_outfit_picker_dialog",
        displayName = "Ready Kit Outfit Picker Dialog",
        relativeFilePath = "EventReminderDialog.kt",
        composableSymbol = "ReadyKitOutfitPickerDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            ReadyKitOutfitPickerDialog(
                options = listOf(
                    ReadyKitOutfitOption(folderId = OverlayFixtureFactory.OUTFIT_FOLDER_ID.toString(), label = "Festival Gala"),
                ),
                selectedFolderId = OverlayFixtureFactory.OUTFIT_FOLDER_ID.toString(),
                selectedLabel = "Festival Gala",
                onSelect = { _, _ -> },
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "ready_kit_look_preset_picker_dialog",
        displayName = "Ready Kit Look Preset Picker Dialog",
        relativeFilePath = "EventReminderDialog.kt",
        composableSymbol = "ReadyKitLookPresetPickerDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            ReadyKitLookPresetPickerDialog(
                presets = listOf(
                    SavedLookPreset(
                        id = "preset-sunset",
                        name = "Sunset Glow",
                        settings = CinematicLookSettings(),
                    ),
                ),
                selectedPresetId = "preset-sunset",
                selectedPresetName = "Sunset Glow",
                onSelect = { _, _ -> },
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "ready_kit_friends_picker_dialog",
        displayName = "Ready Kit Friends Picker Dialog",
        relativeFilePath = "EventReminderDialog.kt",
        composableSymbol = "ReadyKitFriendsPickerDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            ReadyKitFriendsPickerDialog(
                friends = listOf(
                    ReadyKitFriendOption(
                        agentId = OverlayFixtureFactory.PARTNER_ID.toString(),
                        displayName = "Jane Linden",
                        online = true,
                    ),
                ),
                selectedFriendIds = listOf(OverlayFixtureFactory.PARTNER_ID.toString()),
                onConfirm = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "gesture_editor_loader_dialog",
        displayName = "Gesture Editor Loader Dialog",
        relativeFilePath = "GestureEditorDialog.kt",
        composableSymbol = "GestureEditorLoaderDialog",
        archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
        rendersAsDialog = true,
        content = { host ->
            GestureEditorLoaderDialog(
                host = host,
                item = fixtureInventoryItem(name = "Wave Hello", assetType = 21),
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "group_notice_attachment_picker_sheet",
        displayName = "Group Notice Attachment Picker Sheet",
        relativeFilePath = "InventorySharePickerSheet.kt",
        composableSymbol = "GroupNoticeAttachmentPickerSheet",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            GroupNoticeAttachmentPickerSheet(
                host = host,
                onSelectItem = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "balance_and_payments_dialog",
        displayName = "Balance And Payments Dialog",
        relativeFilePath = "LindenPaymentModal.kt",
        composableSymbol = "BalanceAndPaymentsDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            BalanceAndPaymentsDialog(
                host = host,
                onDismiss = {},
                onOpenTransactions = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "material_color_picker_dialog",
        displayName = "Material Color Picker Dialog",
        relativeFilePath = "MaterialEditorDialog.kt",
        composableSymbol = "MaterialColorPickerDialog",
        archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            MaterialColorPickerDialog(
                label = "Base Color Factor",
                initialR = 0.8f,
                initialG = 0.45f,
                initialB = 0.25f,
                onConfirm = { _, _, _ -> },
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "ao_import_result_dialog",
        displayName = "AO Import Result Dialog",
        relativeFilePath = "WorldAoDrawer.kt",
        composableSymbol = "AoImportResultDialog",
        archetype = OverlayArchetype.WORLD_HUD_DRAWER,
        rendersAsDialog = true,
        content = { _ ->
            AoImportResultDialog(
                setName = "Daily Walks",
                importedCount = 12,
                populatedSlotCount = 6,
                missingAnimations = listOf("Run Fast 02"),
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "add_animation_to_ao_dialog",
        displayName = "Add Animation To AO Dialog",
        relativeFilePath = "WorldAoDrawer.kt",
        composableSymbol = "AddAnimationToAoDialog",
        archetype = OverlayArchetype.WORLD_HUD_DRAWER,
        rendersAsDialog = true,
        content = { host ->
            AddAnimationToAoDialog(
                host = host,
                item = fixtureInventoryItem(name = "Elegant Walk", assetType = 20),
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "ao_rename_set_dialog",
        displayName = "AO Rename Set Dialog",
        relativeFilePath = "WorldAoDrawer.kt",
        composableSymbol = "AoRenameSetDialog",
        archetype = OverlayArchetype.WORLD_HUD_DRAWER,
        rendersAsDialog = true,
        content = { host ->
            AoRenameSetDialog(
                name = "Daily Walks",
                onNameChange = {},
                worldInput = host.worldInput,
                onSave = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "confirm_discard_changes_dialog",
        displayName = "Confirm Discard Changes Dialog",
        relativeFilePath = "components/ConfirmDestructiveDialog.kt",
        composableSymbol = "ConfirmDiscardChangesDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            ConfirmDiscardChangesDialog(
                onDiscard = {},
                onKeepEditing = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "scanned_local_region_confirm_dialog",
        displayName = "Scanned Local Region Confirm Dialog",
        relativeFilePath = "qr/QrPairingSheet.kt",
        composableSymbol = "ScannedLocalRegionConfirmDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            ScannedLocalRegionConfirmDialog(
                payload = PairingPayload.LocalRegion(
                    loginUrl = "https://192.168.1.42:9000/",
                    inviteCode = "AHERN-42",
                    label = "Studio Sandbox",
                ),
                onConfirm = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "group_pass_sheet",
        displayName = "Group Pass Sheet",
        relativeFilePath = "qr/ResidentPassSheet.kt",
        composableSymbol = "GroupPassSheet",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            GroupPassSheet(
                groupId = OverlayFixtureFactory.GROUP_ID,
                groupName = "Ahern Builders Collective",
                onCopyPayload = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "auto_replace_delete_list_dialog",
        displayName = "Auto Replace Delete List Dialog",
        relativeFilePath = "AutoReplaceSettingsScreen.kt",
        composableSymbol = "AutoReplaceDeleteListDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            AutoReplaceDeleteListDialog(
                candidate = AutoReplaceList(name = "Emotes", entries = mapOf("brb" to "be right back")),
                onConfirm = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "new_auto_replace_list_dialog",
        displayName = "New Auto Replace List Dialog",
        relativeFilePath = "AutoReplaceSettingsScreen.kt",
        composableSymbol = "NewAutoReplaceListDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            NewAutoReplaceListDialog(
                existingNames = listOf("Emotes"),
                onDismiss = {},
                onCreate = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "auto_replace_entry_editor_dialog",
        displayName = "Auto Replace Entry Editor Dialog",
        relativeFilePath = "AutoReplaceSettingsScreen.kt",
        composableSymbol = "AutoReplaceEntryEditorDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            AutoReplaceEntryEditorDialog(
                request = EntryEditorRequest(
                    listName = "Emotes",
                    originalKeyword = "brb",
                    initialKeyword = "brb",
                    initialReplacement = "be right back",
                ),
                onDismiss = {},
                onSave = { _, _ -> },
                onDelete = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "add_block_dialog",
        displayName = "Add Block Dialog",
        relativeFilePath = "BlockedListScreen.kt",
        composableSymbol = "AddBlockDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            AddBlockDialog(
                host = host,
                initialMode = AddBlockMode.RESIDENT,
                onDismiss = {},
                onAddMute = { _, _, _, _ -> },
                onAddSound = { _, _ -> },
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "build_studio_bulk_script_confirm_dialog",
        displayName = "Build Studio Bulk Script Confirm Dialog",
        relativeFilePath = "BuildStudioContentsTab.kt",
        composableSymbol = "BuildStudioBulkScriptConfirmDialog",
        archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
        rendersAsDialog = true,
        content = { host ->
            BuildStudioBulkScriptConfirmDialog(
                pendingBulkScriptAction = BulkScriptAction.RESET_ALL,
                onPendingBulkScriptActionChange = {},
                scriptItems = listOf(OverlayFixtureFactory.sampleTaskScriptItem()),
                objId = OverlayFixtureFactory.OBJECT_ID,
                boxName = "Ahern Plaza Kiosk",
                canModify = true,
                readOnlyMsg = "Read-only object",
                backend = remember(host) { fixtureBuildBackend(host) },
                onStatus = { _, _ -> },
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "build_studio_add_item_dialog",
        displayName = "Build Studio Add Item Dialog",
        relativeFilePath = "BuildStudioObjectTab.kt",
        composableSymbol = "BuildStudioAddItemDialog",
        archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
        rendersAsDialog = true,
        content = { host ->
            val item = fixtureInventoryItem()
            BuildStudioAddItemDialog(
                host = host,
                backend = remember(host) { fixtureBuildBackend(host) },
                selectedObject = fixtureSimObject(),
                inventoryState = InventoryState(
                    rootId = OverlayFixtureFactory.ROOT_FOLDER_ID,
                    items = mapOf(OverlayFixtureFactory.ROOT_FOLDER_ID to listOf(item)),
                ),
                isCrawling = false,
                canMutateContents = true,
                canModifyObject = true,
                readOnlyObjectMsg = "Read-only object",
                onDismiss = {},
                onRequestNoCopyMove = {},
                onStatus = { _, _ -> },
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "add_contact_dialog",
        displayName = "Add Contact Dialog",
        relativeFilePath = "ContactsScreen.kt",
        composableSymbol = "AddContactDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            AddContactDialog(
                host = host,
                candidates = listOf(
                    AddContactCandidate(
                        id = OverlayFixtureFactory.PARTNER_ID,
                        name = "Jane Linden",
                        sourceLabel = "Friend",
                    ),
                ),
                existingContactsById = emptyMap(),
                onDismiss = {},
                onSave = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "estate_covenant_notecard_picker_sheet",
        displayName = "Estate Covenant Notecard Picker Sheet",
        relativeFilePath = "EstateCovenantTab.kt",
        composableSymbol = "EstateCovenantNotecardPickerSheet",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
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
        rendersAsDialog = true,
        content = { host ->
            EstateMessageDialog(
                host = host,
                canEdit = true,
                disconnectedMsg = "Disconnected",
                onDismiss = {},
                onStatus = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "inventory_material_picker_dialog",
        displayName = "Inventory Material Picker Dialog",
        relativeFilePath = "EstateTerrainTab.kt",
        composableSymbol = "InventoryMaterialPickerDialog",
        archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
        rendersAsDialog = true,
        content = { host ->
            InventoryMaterialPickerDialog(
                host = host,
                title = "Select Terrain Material",
                onSelectMaterial = {},
                onDismiss = {},
                onFetchFolder = { _, _ -> },
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "grid_search_event_detail_dialog",
        displayName = "Grid Search Event Detail Dialog",
        relativeFilePath = "GridSearchDetailDialogs.kt",
        composableSymbol = "GridSearchEventDetailDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            GridSearchEventDetailDialog(
                info = EventDirectoryInfo(
                    eventId = 9001L,
                    creator = "Jane Linden",
                    name = "Ahern Acoustic Night",
                    category = "Live Music",
                    description = "Acoustic set in the plaza pavilion.",
                    date = "2026-06-15 19:00 SLT",
                    dateUtc = 1_781_550_000L,
                    durationMinutes = 60L,
                    cover = 0L,
                    amount = 0L,
                    simName = "Ahern",
                    globalX = 256128.0,
                    globalY = 256128.0,
                    globalZ = 25.0,
                    eventFlags = 0L,
                ),
                ownerId = OverlayFixtureFactory.PARTNER_ID,
                hasEventDraft = true,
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
        surfaceId = "grid_search_group_detail_dialog",
        displayName = "Grid Search Group Detail Dialog",
        relativeFilePath = "GridSearchDetailDialogs.kt",
        composableSymbol = "GridSearchGroupDetailDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            GridSearchGroupDetailDialog(
                profile = fixtureGroupProfile(),
                isMember = false,
                needsFeeConfirmation = false,
                isConnected = true,
                groupJoinController = remember { GroupJoinController() },
                onOpenFounderProfile = {},
                onActivateTag = {},
                onStartGroupChat = {},
                onDispatchJoin = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "post_group_notice_dialog",
        displayName = "Post Group Notice Dialog",
        relativeFilePath = "GroupsScreen.kt",
        composableSymbol = "PostGroupNoticeDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            PostGroupNoticeDialog(
                host = host,
                group = fixtureGroupInfo(),
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "invite_group_member_dialog",
        displayName = "Invite Group Member Dialog",
        relativeFilePath = "GroupsScreen.kt",
        composableSymbol = "InviteGroupMemberDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            InviteGroupMemberDialog(
                host = host,
                group = fixtureGroupInfo(),
                roles = listOf(fixtureGroupRole()),
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "map_inspector_sheet",
        displayName = "Map Inspector Sheet",
        relativeFilePath = "MapInspectorUi.kt",
        composableSymbol = "MapInspectorSheet",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = false,
        content = { host ->
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            val snack = remember { SnackbarHostState() }
            val clipboard = LocalClipboard.current
            val uiState = remember {
                MapUiState(
                    initialViewport = WorldMapViewport(centerGridX = 1000f, centerGridY = 1000f),
                    initialOverlayLayers = WorldMapOverlayLayers(),
                )
            }
            MapInspectorSheet(
                host = host,
                context = context,
                uiState = uiState,
                modifier = Modifier.fillMaxWidth(),
                isConnected = true,
                disconnectedMsg = "Disconnected",
                r = RegionInfo(name = "Ahern", access = 13, handle = 1_099_511_627_776L),
                teleportHistory = TeleportHistoryState(),
                mapBlocks = mapOf(
                    (1000 to 1000) to MapBlockInfo(
                        x = 1000,
                        y = 1000,
                        name = "Ahern",
                        access = 13,
                        regionFlags = 0L,
                        waterHeight = 20,
                        agents = 18,
                        mapImageId = OverlayFixtureFactory.TEXTURE_ITEM_ID,
                    ),
                ),
                mapBlocksFetchedAtMs = DETERMINISTIC_EPOCH_MS,
                mapItems = emptyMap(),
                activeBeacon = null,
                trackedFriend = null,
                scope = scope,
                snack = snack,
                clipboard = clipboard,
                destination = "Ahern/128/128/25",
                onDestinationChange = {},
                parsedDestination = SlurlDestination(region = "Ahern", x = 128, y = 128, z = 25),
                triggerTeleport = {},
                triggerRegionSearch = { _, _, _ -> },
                selectSearchResult = { _, _ -> },
                minTileSizePx = 32f,
                onWorldZoomLevelChange = {},
                activeInspectorTab = "teleport",
                onActiveInspectorTabChange = {},
                landmarkUnresolvedMsg = "Unresolved landmark",
                landmarkReadOnlyMsg = "Read-only landmark",
                displayLandmarks = listOf(
                    ResolvedLandmark(
                        itemId = OverlayFixtureFactory.LANDMARK_ITEM_ID,
                        assetId = OverlayFixtureFactory.TEXTURE_ITEM_ID,
                        name = "Ahern Welcome Plaza",
                        description = "Main hub",
                        isFavorite = true,
                        regionName = "Ahern",
                    ),
                ),
                syncSelectedCoords = { _, _, _ -> },
                activeMapItemTypes = emptyList(),
                onBookmarkNameInputChange = {},
                onBookmarkPinToFavoritesChange = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "map_bookmark_dialog",
        displayName = "Map Bookmark Dialog",
        relativeFilePath = "MapInspectorUi.kt",
        composableSymbol = "MapBookmarkDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            val scope = rememberCoroutineScope()
            val snack = remember { SnackbarHostState() }
            MapBookmarkDialog(
                host = host,
                isConnected = true,
                disconnectedMsg = "Disconnected",
                scope = scope,
                snack = snack,
                bookmarkNameInput = "Ahern Welcome Plaza",
                onBookmarkNameInputChange = {},
                bookmarkPinToFavorites = true,
                onBookmarkPinToFavoritesChange = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "map_slurl_qr_sheet",
        displayName = "Map SLurl QR Sheet",
        relativeFilePath = "MapInspectorUi.kt",
        composableSymbol = "MapSlurlQrSheet",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            MapSlurlQrSheet(
                agentPositionFlow = remember { MutableStateFlow(Vec3(128f, 128f, 25f)) },
                qrRegion = "Ahern",
                qrX = 128,
                qrY = 128,
                parsedZ = 25,
                fallbackZ = 25,
                qrGridHost = null,
                onCopySlurl = {},
                onDismiss = {},
                onScanQrClick = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "offline_grid_clear_grid_dialog",
        displayName = "Offline Grid Clear Grid Dialog",
        relativeFilePath = "OfflineGridScreen.kt",
        composableSymbol = "OfflineGridClearGridDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            OfflineGridClearGridDialog(
                target = GridCacheSummary(
                    gridKey = "agni.lindenlab.com",
                    bytesUsed = 64L * 1024L * 1024L,
                    isActive = true,
                ),
                host = host,
                customGrids = emptyList(),
                isSessionConnected = true,
                onConfirm = {},
                onConfirmAndRelog = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "offline_notecard_reader_sheet",
        displayName = "Offline Notecard Reader Sheet",
        relativeFilePath = "OfflineInventoryTab.kt",
        composableSymbol = "OfflineNotecardReaderSheet",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            OfflineNotecardReaderSheet(
                notecard = OpenedOfflineNotecard(
                    entry = OfflineInventorySearchEntry(
                        item = OfflineInventoryItem(
                            id = OverlayFixtureFactory.NOTECARD_ITEM_ID.toString(),
                            parentId = OverlayFixtureFactory.OUTFIT_FOLDER_ID.toString(),
                            name = "Ahern Visitor Guide",
                            description = "Cached plaza guide",
                            assetType = 7,
                            invType = 7,
                            assetId = OverlayFixtureFactory.TEXTURE_ITEM_ID.toString(),
                        ),
                        folderPath = "Notecards/Guides",
                        inOutfitFolder = false,
                        isNotecardCached = true,
                    ),
                    bodyText = "Welcome to Ahern Plaza! Visit secondlife://Ahern/128/128/25.",
                    slurls = listOf(SlurlDestination(region = "Ahern", x = 128, y = 128, z = 25)),
                ),
                onCopyText = { _, _, _ -> },
                onConnectAndTeleport = {},
                onSaveAsOutboxDraft = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "persona_option_picker_dialog",
        displayName = "Persona Option Picker Dialog",
        relativeFilePath = "RoleplayStudioUi.kt",
        composableSymbol = "PersonaOptionPickerDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            PersonaOptionPickerDialog(
                title = "Select Persona Outfit",
                options = listOf("outfit-1" to "Explorer Coat", "outfit-2" to "Formal Suit"),
                selectedId = "outfit-1",
                worldInput = host.worldInput,
                onSelect = { _, _ -> },
                onDismiss = {},
                dialogTestTag = "persona_option_picker_dialog",
                searchTestTag = "persona_option_picker_search",
                listTestTag = "persona_option_picker_list",
                noneOptionTestTag = "persona_option_picker_none",
                optionTestTagPrefix = "persona_option_",
                emptySearchTestTag = "persona_option_picker_empty",
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "routines_and_rules_dialog",
        displayName = "Routines And Rules Dialog",
        relativeFilePath = "RoutinesAndRulesScreen.kt",
        composableSymbol = "RoutinesAndRulesDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            RoutinesAndRulesDialog(
                host = host,
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "routine_builder_sheet",
        displayName = "Routine Builder Sheet",
        relativeFilePath = "RoutineBuilderUi.kt",
        composableSymbol = "RoutineBuilderSheet",
        archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            RoutineBuilderSheet(
                initialRoutine = fixtureQuickRoutine(),
                availableAoSetNames = listOf("Daily Walks", "Dance Club"),
                availableOutfits = listOf(RoutineOutfitOption(name = "Club Neon")),
                availableLandmarks = listOf(
                    RoutineLandmarkOption(
                        label = "Ahern Welcome Plaza",
                        destination = "secondlife://Ahern/128/128/25",
                    ),
                ),
                onDismiss = {},
                onSave = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "automation_rule_editor_sheet",
        displayName = "Automation Rule Editor Sheet",
        relativeFilePath = "RoutinesAndRulesScreen.kt",
        composableSymbol = "AutomationRuleEditorSheet",
        archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            AutomationRuleEditorSheet(
                initialRule = AutomationRule(
                    id = "rule-ahern",
                    name = "Enter Ahern Club Mode",
                    routineId = "routine-ahern-club",
                    triggerType = AutomationTriggerType.REGION_ENTER,
                    matchValue = "Ahern",
                ),
                allRoutines = listOf(fixtureQuickRoutine()),
                availableContactSets = listOf(
                    ContactSet(id = "set-vip", name = "VIP Friends"),
                ),
                onDismiss = {},
                onSave = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "bookmark_edit_dialog",
        displayName = "Bookmark Edit Dialog",
        relativeFilePath = "SoundParcelStreamSection.kt",
        composableSymbol = "BookmarkEditDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            BookmarkEditDialog(
                title = "Edit Stream Bookmark",
                initialLabel = "SomaFM Groove Salad",
                urlSubtitle = "https://ice1.somafm.com/groovesalad-128-mp3",
                onConfirm = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "resident_picker_dialog",
        displayName = "Resident Picker Dialog",
        relativeFilePath = "InventoryDialogs.kt",
        composableSymbol = "ResidentPickerDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            ResidentPickerDialog(
                target = InventoryTarget.Item(fixtureInventoryItem()),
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
        rendersAsDialog = true,
        content = { _ ->
            ManageMediaSitesDialog(
                snapshot = MediaFilterSnapshot(
                    allowedDomains = listOf("somafm.com"),
                    blockedDomains = listOf("ads.example.invalid"),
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
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            RenameOutfitDialog(
                host = host,
                initialName = "Festival Gala",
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
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            AttachmentPointPickerDialog(
                itemName = "Ahern Lantern",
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
        rendersAsDialog = true,
        content = { host ->
            SaveShapeAsDialog(
                host = host,
                initialName = "Athletic Shape v2",
                onDismiss = {},
                onSave = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "parcel_eject_confirm_dialog",
        displayName = "Parcel Eject Confirm Dialog",
        relativeFilePath = "ParcelModerationDialogs.kt",
        composableSymbol = "ParcelEjectConfirmDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            ParcelEjectConfirmDialog(
                residentName = "Griefer Bot",
                isConnected = true,
                testTagPrefix = "parcel_eject_confirm",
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
        rendersAsDialog = true,
        content = { host ->
            ProfileFriendControlsDialog(
                host = host,
                friend = Friend(
                    id = OverlayFixtureFactory.PARTNER_ID,
                    name = "Jane Linden",
                    online = true,
                    rightsGiven = 1,
                    rightsHas = 1,
                ),
                residentName = "Jane Linden",
                isConnected = true,
                onStatus = { _, _ -> },
                onFriendRemoved = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "invite_resident_to_group_dialog",
        displayName = "Invite Resident To Group Dialog",
        relativeFilePath = "ProfileSocialSheets.kt",
        composableSymbol = "InviteResidentToGroupDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            InviteResidentToGroupDialog(
                host = host,
                inviteeId = OverlayFixtureFactory.PARTNER_ID,
                inviteeName = "Jane Linden",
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
        rendersAsDialog = true,
        content = { _ ->
            UriObjectImInfoSheet(
                info = PendingObjectImInfo(
                    objectId = OverlayFixtureFactory.OBJECT_ID,
                    name = "Ahern Welcome Greeter",
                    ownerId = OverlayFixtureFactory.PARTNER_ID,
                    slurl = SlurlDestination(region = "Ahern", x = 128, y = 128, z = 25),
                    rawSlurl = "secondlife://Ahern/128/128/25",
                    groupOwned = false,
                    sourceLabel = "Local Chat",
                ),
                ownerName = "Jane Linden",
                onDismiss = {},
                onOpenOwner = { _, _ -> },
                onTeleportToSlurl = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "attachment_conflict_resolver_sheet",
        displayName = "Attachment Conflict Resolver Sheet",
        relativeFilePath = "AttachmentOccupancyUi.kt",
        composableSymbol = "AttachmentConflictResolverSheet",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            val occupied = OccupiedAttachmentEntry(
                itemId = OverlayFixtureFactory.TEXTURE_ITEM_ID,
                name = "Classic Lantern",
            )
            val slot = AttachmentSlotOccupancy(
                pointId = 6,
                pointName = "Right Hand",
                isHud = false,
                region = AttachmentBodyRegion.ARMS_AND_HANDS,
                items = listOf(occupied),
            )
            AttachmentConflictResolverSheet(
                preview = AttachConflictPreview(
                    item = fixtureInventoryItem(name = "Festival Torch"),
                    resolvedTargetId = OverlayFixtureFactory.TEXTURE_ITEM_ID,
                    targetPointId = 6,
                    targetPointName = "Right Hand",
                    add = false,
                    currentWornCount = 12,
                    projectedWornCount = 12,
                    alreadyWorn = false,
                    displacedItems = listOf(occupied),
                    exceedsAttachmentCap = false,
                ),
                currentSnapshot = AttachmentOccupancySnapshot(
                    totalWorn = 12,
                    slots = listOf(slot),
                ),
                canMutate = true,
                onDismiss = {},
                onAddStack = {},
                onPickFreeSlot = {},
                onConfirmReplace = {},
                onDetachWornItem = { _, _ -> },
                onRetryAttach = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "gesture_asset_step_editor_dialog",
        displayName = "Gesture Asset Step Editor Dialog",
        relativeFilePath = "GestureStepEditorDialogs.kt",
        composableSymbol = "GestureAssetStepEditorDialog",
        archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            GestureAssetStepEditorDialog(
                request = GestureStepEditorRequest(kind = GestureStepKind.ANIMATION),
                assetType = 20,
                sourceItems = listOf(fixtureInventoryItem(name = "Wave Animation", assetType = 20)),
                initialName = "Wave Animation",
                initialAssetId = OverlayFixtureFactory.TEXTURE_ITEM_ID,
                isCrawling = false,
                title = "Add Animation Step",
                dialogTestTag = "gesture_asset_step_editor_dialog",
                confirmStepLabel = "Add Step",
                searchLabel = "Search animations",
                emptyMessage = "No animations found",
                pickerLoadState = AssetPickerLoadState(),
                onReload = {},
                textFieldModifier = { Modifier },
                filterDispatcher = Dispatchers.Unconfined,
                buildStep = { name, assetId ->
                    GestureStep.Animation(name = name, assetId = assetId)
                },
                onConfirm = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "build_studio_media_remove_confirm_dialog",
        displayName = "Build Studio Media Remove Confirm Dialog",
        relativeFilePath = "BuildStudioMediaSection.kt",
        composableSymbol = "BuildStudioMediaRemoveConfirmDialog",
        archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            BuildStudioMediaRemoveConfirmDialog(
                targetFaceLabel = "Face 0",
                authoringEnabled = true,
                onDismiss = {},
                onConfirm = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "offline_language_packs_sheet",
        displayName = "Offline Language Packs Sheet",
        relativeFilePath = "ChatTranslationSettingsSection.kt",
        composableSymbol = "OfflineLanguagePacksSheet",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            OfflineLanguagePacksSheet(
                downloadedModels = setOf("es", "ja"),
                packStates = mapOf(
                    "es" to LanguagePackDownloadState.Downloaded("es"),
                    "fr" to LanguagePackDownloadState.Downloading("fr"),
                ),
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
        rendersAsDialog = true,
        content = { _ ->
            TranslationTargetLanguageSheet(
                selectedCode = "en",
                onSelect = {},
                onDismiss = {},
                followsAppLanguage = true,
                onSelectFollowAppLanguage = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "token_color_picker_dialog",
        displayName = "Token Color Picker Dialog",
        relativeFilePath = "CustomThemeStudioSection.kt",
        composableSymbol = "TokenColorPickerDialog",
        archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            TokenColorPickerDialog(
                token = CustomThemeJsonCodec.EDITABLE_THEME_TOKENS.first(),
                initialHex = "#4B8BBE",
                onColorChange = {},
                onDismiss = {},
                onCancel = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "debug_setting_editor_sheet",
        displayName = "Debug Setting Editor Sheet",
        relativeFilePath = "DebugSettingsScreen.kt",
        composableSymbol = "DebugSettingEditorSheet",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            val look = LocalLinkpointLook.current
            DebugSettingEditorSheet(
                entry = DebugSettingEntry(
                    key = "render_draw_distance",
                    category = SettingsCategory.GRAPHICS_PHOTOTOOLS,
                    valueType = PrefValueType.INT,
                    storedValue = TypedPrefValue.IntVal(128),
                ),
                categoryLabel = "Graphics",
                typeLabel = "Integer",
                buttonShape = look.buttonShape,
                onDismiss = {},
                onCopy = {},
                onReset = { null },
                onApply = { null },
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "assign_member_roles_dialog",
        displayName = "Assign Member Roles Dialog",
        relativeFilePath = "GroupRoleAndBanDialogs.kt",
        composableSymbol = "AssignMemberRolesDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            val role = fixtureGroupRole()
            AssignMemberRolesDialog(
                member = GroupMember(
                    agentId = OverlayFixtureFactory.PARTNER_ID,
                    contribution = 512,
                    onlineStatus = "Online",
                    agentPowers = GroupPowers.MEMBER_INVITE or GroupPowers.ROLE_ASSIGN_MEMBER,
                    title = "Builder",
                    isOwner = false,
                ),
                memberName = "Jane Linden",
                roles = listOf(role),
                initialAssignedRoleIds = setOf(role.roleId),
                ownerRoleId = UUID.fromString("00000000-0000-0000-0000-000000000999"),
                selfId = UUID.fromString("00000000-0000-0000-0000-000000000001"),
                effectivePowers = GroupPowers.MEMBER_INVITE or GroupPowers.ROLE_ASSIGN_MEMBER,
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
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            BanConfirmDialog(
                targetName = "Griefer Bot",
                groupName = "Ahern Builders Collective",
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
        rendersAsDialog = true,
        content = { host ->
            BanResidentDialog(
                host = host,
                knownNames = mapOf(OverlayFixtureFactory.PARTNER_ID to "Jane Linden"),
                protectedIds = emptySet(),
                onSelectResident = { _, _ -> },
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "delete_role_confirm_dialog",
        displayName = "Delete Role Confirm Dialog",
        relativeFilePath = "GroupRoleAndBanDialogs.kt",
        composableSymbol = "DeleteRoleConfirmDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            DeleteRoleConfirmDialog(
                role = fixtureGroupRole(),
                groupName = "Ahern Builders Collective",
                onConfirm = { null },
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "create_group_dialog",
        displayName = "Create Group Dialog",
        relativeFilePath = "GroupSettingsDialogs.kt",
        composableSymbol = "CreateGroupDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            CreateGroupDialog(
                host = host,
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "quick_routine_preview_dialog",
        displayName = "Quick Routine Preview Dialog",
        relativeFilePath = "QuickRoutinesSection.kt",
        composableSymbol = "QuickRoutinePreviewDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            QuickRoutinePreviewDialog(
                routine = fixtureQuickRoutine(),
                canRun = true,
                onDismiss = {},
                onConfirmRun = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "link_alt_picker_dialog",
        displayName = "Link Alt Picker Dialog",
        relativeFilePath = "ResidentIdentityLinksUi.kt",
        composableSymbol = "LinkAltPickerDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            LinkAltPickerDialog(
                host = host,
                targetDisplayName = "Jane Linden",
                candidates = listOf(
                    AltLinkCandidate(
                        id = OverlayFixtureFactory.PARTNER_ID,
                        displayName = "Jane Builder Alt",
                    ),
                ),
                onSelectAlt = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "ui_sound_inventory_picker_dialog",
        displayName = "UI Sound Inventory Picker Dialog",
        relativeFilePath = "SoundUiSoundsTab.kt",
        composableSymbol = "UiSoundInventoryPickerDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            UiSoundInventoryPickerDialog(
                host = host,
                effect = UiSoundEffect.IM_RECEIVED,
                onSelectSound = {},
                onDismiss = {},
                filterDispatcher = Dispatchers.Unconfined,
                onFetchFolders = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "wearable_color_tint_picker_dialog",
        displayName = "Wearable Color Tint Picker Dialog",
        relativeFilePath = "WearableColorTintUi.kt",
        composableSymbol = "WearableColorTintPickerDialog",
        archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            WearableColorTintPickerDialog(
                slotLabel = "Jacket Tint",
                initialTint = Triple(0.3f, 0.6f, 0.9f),
                onConfirm = { _, _, _ -> },
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "create_soundboard_pack_dialog",
        displayName = "Create Soundboard Pack Dialog",
        relativeFilePath = "WorldGesturesSoundboardUi.kt",
        composableSymbol = "CreateSoundboardPackDialog",
        archetype = OverlayArchetype.WORLD_HUD_DRAWER,
        rendersAsDialog = true,
        content = { _ ->
            CreateSoundboardPackDialog(
                onCreate = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "gesture_tile_customize_dialog",
        displayName = "Gesture Tile Customize Dialog",
        relativeFilePath = "WorldGesturesSoundboardUi.kt",
        composableSymbol = "GestureTileCustomizeDialog",
        archetype = OverlayArchetype.WORLD_HUD_DRAWER,
        rendersAsDialog = true,
        content = { _ ->
            GestureTileCustomizeDialog(
                gesture = ActiveGesture(
                    itemId = OverlayFixtureFactory.TEXTURE_ITEM_ID,
                    assetId = OverlayFixtureFactory.TEXTURE_ITEM_ID,
                    name = "Cheer Applause",
                    trigger = "/cheer",
                    loaded = true,
                ),
                isFavorite = true,
                packs = listOf(
                    GestureSoundboardPack(
                        id = "pack-club",
                        name = "Club",
                        gestureIds = listOf(OverlayFixtureFactory.TEXTURE_ITEM_ID),
                    ),
                ),
                currentStyle = GestureTileStyle(),
                onToggleFavorite = {},
                onTogglePack = { _, _ -> },
                onCreatePack = {},
                onDeletePack = {},
                onSelectStyle = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "build_studio_deed_confirm_dialog",
        displayName = "Build Studio Deed Confirm Dialog",
        relativeFilePath = "BuildStudioSections.kt",
        composableSymbol = "BuildStudioDeedConfirmDialog",
        archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            BuildStudioDeedConfirmDialog(
                localId = 1001L,
                inspectInfo = ObjectInspectInfo(
                    objectId = OverlayFixtureFactory.OBJECT_ID,
                    groupId = OverlayFixtureFactory.GROUP_ID,
                    name = "Ahern Plaza Kiosk",
                ),
                groups = listOf(fixtureGroupInfo()),
                knownNames = mapOf(OverlayFixtureFactory.GROUP_ID to "Ahern Builders Collective"),
                onConfirmDeed = { _, _ -> },
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "build_studio_group_picker_dialog",
        displayName = "Build Studio Group Picker Dialog",
        relativeFilePath = "BuildStudioSections.kt",
        composableSymbol = "BuildStudioGroupPickerDialog",
        archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            BuildStudioGroupPickerDialog(
                groups = listOf(fixtureGroupInfo()),
                assignedGroupId = OverlayFixtureFactory.GROUP_ID,
                isConnected = true,
                onSelectGroup = { _, _ -> },
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "model_download_confirmation_dialog",
        displayName = "Model Download Confirmation Dialog",
        relativeFilePath = "ChatTranslationComponents.kt",
        composableSymbol = "ModelDownloadConfirmationDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            ModelDownloadConfirmationDialog(
                prompt = PendingModelDownloadPrompt(
                    sourceLanguage = "ja",
                    targetLanguage = "en",
                    estimatedSizeMb = 32,
                    isMeteredConnection = false,
                    wifiOnlyEnabled = true,
                    messageId = 101L,
                    rawText = "こんにちは",
                ),
                onConfirm = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "error_recovery_modal",
        displayName = "Error Recovery Modal",
        relativeFilePath = "ErrorRecoveryComponents.kt",
        composableSymbol = "ErrorRecoveryModal",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        setup = { app ->
            OverlayFixtureFactory.seedBaseHost(app)
            seedActiveRecoveryError(app.host)
        },
        content = { host ->
            ErrorRecoveryModal(
                host = host,
                onNavigateFallback = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "hop_itinerary_import_dialog",
        displayName = "Hop Itinerary Import Dialog",
        relativeFilePath = "HopItineraryPanel.kt",
        composableSymbol = "HopItineraryImportDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            HopItineraryImportDialog(
                onDismiss = {},
                onScanQr = {},
                onImportRawText = { true },
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "hop_itinerary_name_dialog",
        displayName = "Hop Itinerary Name Dialog",
        relativeFilePath = "HopItineraryPanel.kt",
        composableSymbol = "HopItineraryNameDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            HopItineraryNameDialog(
                title = "Rename Hop Tour",
                initialName = "Weekend Art Walk",
                confirmLabel = "Save",
                onDismiss = {},
                onConfirm = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "inventory_bulk_create_folder_dialog",
        displayName = "Inventory Bulk Create Folder Dialog",
        relativeFilePath = "InventoryBulkActionDialogsSections.kt",
        composableSymbol = "InventoryBulkCreateFolderDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            val snack = remember { SnackbarHostState() }
            val dialogs = remember(host, context) {
                fixtureInventoryBulkDialogsContext(host, context, scope, snack) {
                    showBulkCreateFolderDialog = true
                }
            }
            InventoryBulkCreateFolderDialog(dialogs = dialogs)
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "inventory_bulk_delete_to_trash_dialog",
        displayName = "Inventory Bulk Delete To Trash Dialog",
        relativeFilePath = "InventoryBulkActionDialogsSections.kt",
        composableSymbol = "InventoryBulkDeleteToTrashDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            val snack = remember { SnackbarHostState() }
            val dialogs = remember(host, context) {
                fixtureInventoryBulkDialogsContext(host, context, scope, snack) {
                    confirmBulkDelete = true
                }
            }
            InventoryBulkDeleteToTrashDialog(dialogs = dialogs)
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "inventory_bulk_move_demos_dialog",
        displayName = "Inventory Bulk Move Demos Dialog",
        relativeFilePath = "InventoryBulkActionDialogsSections.kt",
        composableSymbol = "InventoryBulkMoveDemosDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            val snack = remember { SnackbarHostState() }
            val dialogs = remember(host, context) {
                fixtureInventoryBulkDialogsContext(host, context, scope, snack) {
                    pendingDemoTrashPlan = InventoryActionLogic.DemoTrashPlan(
                        folderIds = listOf(OverlayFixtureFactory.OUTFIT_FOLDER_ID),
                        itemIds = listOf(OverlayFixtureFactory.TEXTURE_ITEM_ID),
                    )
                }
            }
            InventoryBulkMoveDemosDialog(dialogs = dialogs)
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "inventory_bulk_move_picker_dialog",
        displayName = "Inventory Bulk Move Picker Dialog",
        relativeFilePath = "InventoryBulkActionDialogsSections.kt",
        composableSymbol = "InventoryBulkMovePickerDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            val snack = remember { SnackbarHostState() }
            val dialogs = remember(host, context) {
                fixtureInventoryBulkDialogsContext(host, context, scope, snack) {
                    showBulkMovePicker = true
                }
            }
            InventoryBulkMovePickerDialog(dialogs = dialogs)
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "inventory_bulk_permanent_delete_dialog",
        displayName = "Inventory Bulk Permanent Delete Dialog",
        relativeFilePath = "InventoryBulkActionDialogsSections.kt",
        composableSymbol = "InventoryBulkPermanentDeleteDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            val snack = remember { SnackbarHostState() }
            val dialogs = remember(host, context) {
                fixtureInventoryBulkDialogsContext(host, context, scope, snack) {
                    confirmBulkPermanentDelete = true
                }
            }
            InventoryBulkPermanentDeleteDialog(dialogs = dialogs)
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "inventory_bulk_share_picker_dialog",
        displayName = "Inventory Bulk Share Picker Dialog",
        relativeFilePath = "InventoryBulkActionDialogsSections.kt",
        composableSymbol = "InventoryBulkSharePickerDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            val snack = remember { SnackbarHostState() }
            val dialogs = remember(host, context) {
                fixtureInventoryBulkDialogsContext(host, context, scope, snack) {
                    showBulkSharePicker = true
                }
            }
            InventoryBulkSharePickerDialog(dialogs = dialogs)
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "inventory_no_copy_restore_guard_dialog",
        displayName = "Inventory No Copy Restore Guard Dialog",
        relativeFilePath = "InventoryBulkActionDialogsSections.kt",
        composableSymbol = "InventoryNoCopyRestoreGuardDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            val snack = remember { SnackbarHostState() }
            val dialogs = remember(host, context) {
                fixtureInventoryBulkDialogsContext(host, context, scope, snack) {
                    pendingNoCopyRestoreItems = listOf(fixtureInventoryItem(name = "No-Copy Lamp", copyable = false))
                }
            }
            InventoryNoCopyRestoreGuardDialog(dialogs = dialogs)
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "inventory_ungroup_folder_dialog",
        displayName = "Inventory Ungroup Folder Dialog",
        relativeFilePath = "InventoryBulkActionDialogsSections.kt",
        composableSymbol = "InventoryUngroupFolderDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            val snack = remember { SnackbarHostState() }
            val dialogs = remember(host, context) {
                fixtureInventoryBulkDialogsContext(host, context, scope, snack) {
                    confirmUngroupFolder = fixtureInventoryFolder()
                }
            }
            InventoryUngroupFolderDialog(dialogs = dialogs)
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "add_land_experience_dialog",
        displayName = "Add Land Experience Dialog",
        relativeFilePath = "LandExperiencesPanel.kt",
        composableSymbol = "AddLandExperienceDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            AddLandExperienceDialog(
                scopeTag = "parcel",
                existingIds = emptySet(),
                findByNameAvailable = true,
                actionBusy = false,
                worldInput = host.worldInput,
                onSearchByName = { Result.success(emptyList()) },
                onSelectExperience = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "rent_lease_confirm_dialog",
        displayName = "Rent Lease Confirm Dialog",
        relativeFilePath = "LandWatchdogPanel.kt",
        composableSymbol = "RentLeaseConfirmDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            RentLeaseConfirmDialog(
                signal = DetectedRentalSignal(
                    source = RentalDetectionSource.PAYMENT,
                    kind = RentalNoticeKind.RECEIPT_OR_RENEWAL,
                    rentBoxId = OverlayFixtureFactory.OBJECT_ID,
                    rentBoxName = "Ahern Skybox Rental Box",
                    ownerName = "Jane Linden",
                    regionName = "Ahern",
                    estimatedExpiryUtcMs = DETERMINISTIC_EPOCH_MS + 7L * 24L * 3600L * 1000L,
                    estimatedCycleDays = 7,
                ),
                onConfirm = { _, _, _, _ -> },
                onDismiss = {},
                zoneId = ZoneOffset.UTC,
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "rent_lease_editor_dialog",
        displayName = "Rent Lease Editor Dialog",
        relativeFilePath = "LandWatchdogPanel.kt",
        composableSymbol = "RentLeaseEditorDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            RentLeaseEditorDialog(
                initial = RentLeaseRecord(
                    id = "lease-ahern-1",
                    rentBoxId = OverlayFixtureFactory.OBJECT_ID,
                    rentBoxName = "Ahern Skybox Rental Box",
                    ownerName = "Jane Linden",
                    parcelName = "Ahern Loft 12",
                    regionName = "Ahern",
                    expiryTimeUtcMs = DETERMINISTIC_EPOCH_MS + 7L * 24L * 3600L * 1000L,
                ),
                defaultSlurl = "secondlife://Ahern/128/128/25",
                defaultParcelName = "Ahern Loft 12",
                onSave = {},
                onDismiss = {},
                zoneId = ZoneOffset.UTC,
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "notification_dnd_rotation_guard_dialog",
        displayName = "Notification DND Rotation Guard Dialog",
        relativeFilePath = "NotificationAlertsPanel.kt",
        composableSymbol = "NotificationDndRotationGuardDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            val coordinator = remember {
                NotificationTonePickerCoordinator(
                    pendingDndRequestProvider = {
                        NotificationTonePickerRequest(
                            channelTitle = "VIP Friend IM",
                            channelKey = "vip_friend_im",
                            ringtoneType = RingtoneManager.TYPE_NOTIFICATION,
                            defaultUri = null,
                            storedTone = null,
                            pickerTitle = "Select VIP IM Tone",
                            onOpenSettings = {},
                        )
                    },
                    onRequestTonePicker = {},
                    onConfirmPendingDndRotation = {},
                    onOpenPendingDndChannelSettings = {},
                    onDismissPendingDndRotation = {},
                )
            }
            NotificationDndRotationGuardDialog(coordinator = coordinator)
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "offline_grid_asset_upload_fee_dialog",
        displayName = "Offline Grid Asset Upload Fee Dialog",
        relativeFilePath = "OfflineGridCards.kt",
        composableSymbol = "OfflineGridAssetUploadFeeDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            OfflineGridAssetUploadFeeDialog(
                pending = PendingStagedAssetUpload(
                    asset = StagedOfflineAsset(
                        id = OverlayFixtureFactory.TEXTURE_ITEM_ID,
                        title = "Plaza Poster.png",
                        assetType = "Texture",
                        sizeBytes = 65_536L,
                    ),
                    quote = AssetUploadQuote(
                        assetType = "texture",
                        inventoryType = "texture",
                        assetTypeCode = 0,
                        invTypeCode = 0,
                        folderId = OverlayFixtureFactory.ROOT_FOLDER_ID,
                        name = "Plaza Poster.png",
                        description = "Staged asset preview",
                        nextOwnerMask = 0x0000_8000,
                        uploaderUrl = "https://example.invalid/upload",
                        uploadPrice = 10,
                    ),
                    payload = ByteArray(16),
                ),
                balanceLinden = 1200,
                busy = false,
                onDismiss = {},
                onConfirm = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "edit_landmark_dialog",
        displayName = "Edit Landmark Dialog",
        relativeFilePath = "PlacesDrawerLandmarkComponents.kt",
        composableSymbol = "EditLandmarkDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            EditLandmarkDialog(
                initialName = "Ahern Welcome Plaza",
                initialDescription = "Main community square",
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
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            SharedClearAllGridsDialog(
                totalReclaimableBytes = 128L * 1024L * 1024L,
                onConfirm = {},
                onDismiss = {},
                isSessionConnected = true,
                onConfirmAndRelog = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "shared_clear_current_grid_dialog",
        displayName = "Shared Clear Current Grid Dialog",
        relativeFilePath = "SharedMultiGridCacheComponents.kt",
        composableSymbol = "SharedClearCurrentGridDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            SharedClearCurrentGridDialog(
                activeGridLabel = "Second Life",
                reclaimableBytes = 64L * 1024L * 1024L,
                onConfirm = {},
                onDismiss = {},
                isSessionConnected = true,
                onConfirmAndRelog = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "shared_clear_grid_dialog",
        displayName = "Shared Clear Grid Dialog",
        relativeFilePath = "SharedMultiGridCacheComponents.kt",
        composableSymbol = "SharedClearGridDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            SharedClearGridDialog(
                target = GridCacheSummary(
                    gridKey = "agni.lindenlab.com",
                    bytesUsed = 64L * 1024L * 1024L,
                    isActive = true,
                ),
                targetLabel = "Second Life",
                onConfirm = {},
                onDismiss = {},
                isSessionConnected = true,
                onConfirmAndRelog = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "shared_session_aware_cache_clear_dialog",
        displayName = "Shared Session Aware Cache Clear Dialog",
        relativeFilePath = "SharedMultiGridCacheComponents.kt",
        composableSymbol = "SharedSessionAwareCacheClearDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            SharedSessionAwareCacheClearDialog(
                title = "Clear Grid Cache",
                message = "Clearing active cache will reload textures on next teleport.",
                onConfirmAndRelog = {},
                onConfirmOnly = {},
                onDismiss = {},
                confirmAndRelogTestTag = "cache_clear_relog",
                confirmOnlyTestTag = "cache_clear_only",
                dismissTestTag = "cache_clear_dismiss",
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "shopping_wishlist_demo_picker_dialog",
        displayName = "Shopping Wishlist Demo Picker Dialog",
        relativeFilePath = "ShoppingWishlistComparisonCards.kt",
        composableSymbol = "ShoppingWishlistDemoPickerDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            val candidate = WishlistDemoLinkCandidate(
                id = OverlayFixtureFactory.OUTFIT_FOLDER_ID,
                name = "Cyber Jacket DEMO",
                isFolder = true,
                score = 92,
            )
            ShoppingWishlistDemoPickerDialog(
                item = ShoppingWishlistItem(
                    id = "wish-1",
                    title = "Cyber Jacket",
                    creatorName = "Jane Linden",
                    priceLinden = 350,
                    regionName = "Ahern",
                ),
                suggestions = listOf(candidate),
                allDemoFolders = listOf(candidate),
                onSelectCandidate = {},
                onUnlinkDemo = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "world_action_derender_confirm_dialog",
        displayName = "World Action Derender Confirm Dialog",
        relativeFilePath = "WorldActionSheetSections.kt",
        composableSymbol = "WorldActionDerenderConfirmDialog",
        archetype = OverlayArchetype.WORLD_HUD_DRAWER,
        rendersAsDialog = true,
        content = { _ ->
            WorldActionDerenderConfirmDialog(
                pendingDerenderPermTarget = OverlayFixtureFactory.OBJECT_ID to AssetBlacklistType.OBJECT,
                displayName = "Flashing Billboard",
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
        rendersAsDialog = false,
        content = { host ->
            WorldActionInlineDeleteConfirmDrawer(
                session = host.session,
                worldActionRoot = fixtureSimObject(),
                displayName = "Plaza Kiosk",
                rlvaAllowsEdit = true,
                disconnectedMsg = "Disconnected",
                onStatus = {},
                onCancel = {},
                onRequestPermanentDelete = {},
                onDismissSheet = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "delete_hud_macro_confirm_dialog",
        displayName = "Delete HUD Macro Confirm Dialog",
        relativeFilePath = "WornHudPanel.kt",
        composableSymbol = "DeleteHudMacroConfirmDialog",
        archetype = OverlayArchetype.WORLD_HUD_DRAWER,
        rendersAsDialog = true,
        content = { _ ->
            DeleteHudMacroConfirmDialog(
                macroLabel = "Toggle Glow",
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
        archetype = OverlayArchetype.WORLD_HUD_DRAWER,
        rendersAsDialog = true,
        content = { _ ->
            DetachAllHudsConfirmDialog(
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
        archetype = OverlayArchetype.WORLD_HUD_DRAWER,
        rendersAsDialog = true,
        content = { _ ->
            DropHudConfirmDialog(
                hudName = "Dance HUD v4",
                confirmTestTag = "drop_hud_confirm",
                cancelTestTag = "drop_hud_cancel",
                onConfirm = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "appearance_bottom_sheet",
        displayName = "Appearance Bottom Sheet",
        relativeFilePath = "AppearancePicker.kt",
        composableSymbol = "AppearanceBottomSheet",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            AppearanceBottomSheet(
                host = host,
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "chat_message_action_sheet",
        displayName = "Chat Message Action Sheet",
        relativeFilePath = "ChatRichContent.kt",
        composableSymbol = "ChatMessageActionSheet",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            ChatMessageActionSheet(
                target = ChatMessageActionTarget(
                    messageId = 42L,
                    senderId = OverlayFixtureFactory.PARTNER_ID,
                    senderName = "Jane Linden",
                    bodyText = "Meet at secondlife://Ahern/128/128/25 in five minutes!",
                    isOutgoing = false,
                    isObject = false,
                    canBlock = true,
                    isMuted = false,
                    canSendIm = true,
                ),
                onDismiss = {},
                onOpenProfile = { _, _ -> },
                onCopyMessage = {},
                onToggleBlock = { _, _, _, _ -> },
                onSendIm = { _, _ -> },
                onTranslateMessage = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "conference_participant_picker_sheet",
        displayName = "Conference Participant Picker Sheet",
        relativeFilePath = "ChatRichContent.kt",
        composableSymbol = "ConferenceParticipantPickerSheet",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            ConferenceParticipantPickerSheet(
                host = host,
                isConnected = true,
                title = "Add Conference Participants",
                subtitle = "Select friends to invite",
                confirmLabel = { count -> "Invite ($count)" },
                excludedIds = emptySet(),
                onDismiss = {},
                onConfirm = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "im_compose_resident_sheet",
        displayName = "IM Compose Resident Sheet",
        relativeFilePath = "ChatRichContent.kt",
        composableSymbol = "ImComposeResidentSheet",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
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
        surfaceId = "estate_object_return_confirm_dialog",
        displayName = "Estate Object Return Confirm Dialog",
        relativeFilePath = "EstateAdminTabs.kt",
        composableSymbol = "EstateObjectReturnConfirmDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            EstateObjectReturnConfirmDialog(
                request = PendingObjectReturn(
                    targetId = OverlayFixtureFactory.PARTNER_ID,
                    label = "Jane Linden",
                    scriptedOnly = false,
                    othersLandOnly = true,
                    allEstateRegions = false,
                ),
                onDismiss = {},
                onConfirm = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "estate_resident_picker_dialog",
        displayName = "Estate Resident Picker Dialog",
        relativeFilePath = "EstateAdminTabs.kt",
        composableSymbol = "EstateResidentPickerDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { _ ->
            EstateResidentPickerDialog(
                candidates = listOf(
                    NearbyAvatar(
                        id = OverlayFixtureFactory.PARTNER_ID,
                        name = "Jane Linden",
                        x = 128,
                        y = 128,
                        z = 25,
                        distance = 5.0,
                    ),
                ),
                knownNames = mapOf(OverlayFixtureFactory.PARTNER_ID to "Jane Linden"),
                onDismiss = {},
                onSelect = { _, _ -> },
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "language_picker_sheet",
        displayName = "Language Picker Sheet",
        relativeFilePath = "LanguagePicker.kt",
        composableSymbol = "LanguagePickerSheet",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            LanguagePickerSheet(
                host = host,
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "edit_display_name_dialog",
        displayName = "Edit Display Name Dialog",
        relativeFilePath = "ProfileInventoryTexturePicker.kt",
        composableSymbol = "EditDisplayNameDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            EditDisplayNameDialog(
                host = host,
                currentAvatarName = AvatarName(
                    agentId = OverlayFixtureFactory.PARTNER_ID,
                    username = "jane.linden",
                    displayName = "Jane Linden",
                    legacyFirstName = "Jane",
                    legacyLastName = "Linden",
                ),
                onUpdated = {},
                onDismiss = {},
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "inventory_texture_picker_dialog",
        displayName = "Inventory Texture Picker Dialog",
        relativeFilePath = "ProfileInventoryTexturePicker.kt",
        composableSymbol = "InventoryTexturePickerDialog",
        archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
        rendersAsDialog = true,
        content = { host ->
            InventoryTexturePickerDialog(
                host = host,
                slot = ProfilePortraitSlot.SECOND_LIFE,
                onSelectTexture = {},
                onDismiss = {},
                filterDispatcher = Dispatchers.Unconfined,
                onFetchFolders = {},
                onFetchFolder = { _, _ -> },
            )
        },
    ),
    ConcreteOverlayEntry(
        surfaceId = "profile_group_inspector_dialog",
        displayName = "Profile Group Inspector Dialog",
        relativeFilePath = "ProfileInventoryTexturePicker.kt",
        composableSymbol = "ProfileGroupInspectorDialog",
        archetype = OverlayArchetype.CONTENT_READER_SHEET,
        rendersAsDialog = true,
        content = { host ->
            ProfileGroupInspectorDialog(
                host = host,
                group = AvatarGroupEntry(
                    groupId = OverlayFixtureFactory.GROUP_ID,
                    groupName = "Ahern Builders Collective",
                    groupTitle = "Architect",
                ),
                onDismiss = {},
                loadGroupProfile = { fixtureGroupProfile() },
            )
        },
    ),
).map { it.copy(requiresVisualSnapshot = false) }
