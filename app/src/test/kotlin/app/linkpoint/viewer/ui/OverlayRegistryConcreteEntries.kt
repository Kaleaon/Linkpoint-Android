package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.RegionBorderGuardState
import app.linkpoint.core.TryOnComplexitySummary
import app.linkpoint.core.TryOnOutfitDiff
import app.linkpoint.core.TryOnOutfitSnapshot
import app.linkpoint.core.audio.MediaFilterPromptRequest
import app.linkpoint.core.audio.MediaFilterSource
import app.linkpoint.core.diagnostics.BugReport
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.diagnostics.TextureConsoleEntry
import app.linkpoint.core.diagnostics.TextureConsoleSnapshot
import app.linkpoint.core.diagnostics.TextureConsoleStreamState
import app.linkpoint.core.diagnostics.TextureStreamerTelemetry
import app.linkpoint.core.inventory.MarketplaceListingStatus
import app.linkpoint.core.inventory.MarketplaceValidationCode
import app.linkpoint.core.inventory.MarketplaceValidationFinding
import app.linkpoint.core.inventory.MarketplaceValidationReport
import app.linkpoint.core.inventory.MarketplaceValidationSeverity
import app.linkpoint.core.mcp.McpPendingApproval
import app.linkpoint.core.mcp.McpToolCategory
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineIcon
import app.linkpoint.core.mcp.QuickRoutineStep
import app.linkpoint.core.model.AccountMaturityState
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.DefaultCreationPermissions
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.GridSearchEventDateMode
import app.linkpoint.core.model.GridSearchLandType
import app.linkpoint.core.model.GridSearchSortOrder
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.LandStatReportState
import app.linkpoint.core.model.LandStatReportType
import app.linkpoint.core.model.LandmarkFolderTree
import app.linkpoint.core.model.ParcelDirectoryInfo
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PathfindingLinkset
import app.linkpoint.core.model.PathfindingLinksetUseType
import app.linkpoint.core.model.PathfindingWalkability
import app.linkpoint.core.model.RegionDebugConsoleCapability
import app.linkpoint.core.model.RegionDebugConsoleEntry
import app.linkpoint.core.model.RegionDebugConsoleEntryKind
import app.linkpoint.core.model.RegionDebugConsoleState
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.model.ScriptPermissionPrompt
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.TeleportSessionState
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.net.AgentControl
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CinematicLookComparisonState
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.CompiledPoseAnim
import app.linkpoint.core.scene.GriefGuardState
import app.linkpoint.core.scene.KeyframeAnim
import app.linkpoint.core.scene.LiveSplitWipeAvailability
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.PoseAnimExportOptions
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.core.scene.SharedSpatialPinEntry
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.scene.SpatialPinCategory
import app.linkpoint.core.scene.SpatialPinColor
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.TurnaroundPreset
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VideoCaptureMode
import app.linkpoint.core.scene.VisualComfortSettings
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.ExplorationContinentId
import app.linkpoint.core.tools.ExplorationContinentProgress
import app.linkpoint.core.tools.ExplorationProgressSummary
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.TeleportRallyMember
import app.linkpoint.core.tools.TeleportRallyMemberStatus
import app.linkpoint.core.tools.TeleportRallyState
import app.linkpoint.core.tools.ViewerAgentVerb
import app.linkpoint.viewer.CrowdReadinessLevel
import app.linkpoint.viewer.CrowdReadinessThresholds
import app.linkpoint.viewer.DisconnectNotice
import app.linkpoint.viewer.GriefPanicShieldState
import app.linkpoint.viewer.PendingSpatialPinImport
import app.linkpoint.viewer.PendingUriAgentAction
import app.linkpoint.viewer.PreTeleportOrigin
import app.linkpoint.viewer.PreTeleportReadinessPrompt
import app.linkpoint.viewer.PreTeleportRequest
import app.linkpoint.viewer.TryOnSessionState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.SleepTimerState
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.calendar.CalendarEventDraft
import app.linkpoint.viewer.data.GroupNotificationRule
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.HudToolbarDockEdge
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.data.OfflineOutboxItem
import app.linkpoint.viewer.data.OfflineOutboxPayload
import app.linkpoint.viewer.data.OfflineOutfitEntry
import app.linkpoint.viewer.data.OutfitTag
import app.linkpoint.viewer.data.OutfitTagFacet
import app.linkpoint.viewer.data.ScriptCompileOutcome
import app.linkpoint.viewer.data.ScriptRevision
import app.linkpoint.viewer.data.ScriptRevisionKind
import app.linkpoint.viewer.data.SnapshotJournalEntry
import app.linkpoint.viewer.data.VisitedRegionRecord
import app.linkpoint.viewer.data.WardrobeHygieneReport
import app.linkpoint.viewer.input.ActionWheelActivationMode
import app.linkpoint.viewer.input.ActionWheelCategory
import app.linkpoint.viewer.input.ActionWheelState
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.lens.NormalizedCropRect
import app.linkpoint.viewer.lens.VisualLensScanResult
import app.linkpoint.viewer.lens.VisualLensScanState
import app.linkpoint.viewer.lens.VisualLensSourceKind
import app.linkpoint.viewer.lens.VisualLensTranslationState
import app.linkpoint.viewer.openShoppingWishlist
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.BedtimeWindDownSheet
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.HingeSafeModalFrame
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.ParcelStatusQuickSheet
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.UnifiedSoundSheetDialog
import app.linkpoint.viewer.ui.crystal.TeleportModalSheetContent
import app.linkpoint.viewer.ui.lens.VisualLensCropOverlay
import app.linkpoint.viewer.ui.lens.VisualLensSheet
import app.linkpoint.viewer.ui.poser.PoseCaptureDialog
import app.linkpoint.viewer.ui.poser.PoserPublishActions
import app.linkpoint.viewer.ui.poser.PoserPublishDialog
import app.linkpoint.viewer.ui.qr.QrPairingSheet
import app.linkpoint.viewer.ui.qr.QrSummaryRow
import app.linkpoint.viewer.ui.qr.ResidentPassSheet
import app.linkpoint.viewer.world.ArCoreAvailabilityStatus
import app.linkpoint.viewer.world.ArSpatialInspectorSubject
import app.linkpoint.viewer.world.CameraPassthroughState
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.HudOption
import app.linkpoint.viewer.world.HudStableKey
import app.linkpoint.viewer.world.HudTapMacro
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.VideoRecordingSnapshot
import app.linkpoint.viewer.world.VideoRecordingState
import app.linkpoint.viewer.world.WorldStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.UUID

private fun CatalogOverlayEntry.toConcreteEntry(relativeFilePath: String): ConcreteOverlayEntry = ConcreteOverlayEntry(
    surfaceId = surfaceId,
    displayName = displayName,
    relativeFilePath = relativeFilePath,
    archetype = archetype,
    catalogId = catalogId,
    rootTag = rootTag,
    rendersAsDialog = rendersAsDialog,
    setup = setup,
    content = content,
)

/**
 * Registers all concrete `*Dialog(s).kt`, `*Sheet(s).kt`, `*Modal(s).kt`, `*Drawer(s).kt`,
 * standalone `*Host.kt`, and `*Deck.kt` files under `app/src/main/kotlin/app/linkpoint/viewer/ui/`
 * (excluding the 3 shared overlay shell primitives under `components/` and multi-overlay
 * coordinator hosts).
 */
@OptIn(ExperimentalMaterial3Api::class)
internal fun buildConcreteOverlayEntries(): List<ConcreteOverlayEntry> {
    val byFile = OverlayRegistry.PRIMARY_CATALOG_ENTRIES.associateBy { entry ->
        entry.sourceFile.substringAfter("/src/main/kotlin/app/linkpoint/viewer/ui/")
    }
    fun catalogBacked(relativeFilePath: String): ConcreteOverlayEntry = requireNotNull(byFile[relativeFilePath]) {
        "Missing catalog entry for $relativeFilePath"
    }.toConcreteEntry(relativeFilePath)

    return listOf(
        // 01. AddCustomGridDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "add_custom_grid_dialog",
            displayName = "Add Custom Grid Dialog",
            relativeFilePath = "AddCustomGridDialog.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                AddCustomGridDialog(
                    onDismiss = {},
                    onAddGrid = { _, _ -> },
                    initialUri = "https://grid.example.org:8002",
                    initialLabel = "Ahern Dev Grid",
                )
            },
        ),
        // 02. ArSpatialInspectorSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "ar_spatial_inspector_sheet",
            displayName = "AR Spatial Inspector Sheet",
            relativeFilePath = "ArSpatialInspectorSheet.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            content = { _ ->
                ArSpatialInspectorSheet(
                    subject = ArSpatialInspectorSubject.OfflineBuild(
                        title = "Ahern Plaza Kiosk",
                        prims = emptyList(),
                        boundsSizeMeters = Vec3(1.5f, 0.8f, 2.2f),
                        landImpact = 4,
                    ),
                    onDismiss = {},
                    availabilityProber = { ArCoreAvailabilityStatus.UNSUPPORTED },
                    initialPermissionGranted = false,
                    enableNativeRenderer = false,
                )
            },
        ),
        // 03. AvatarHealthSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "avatar_health_sheet",
            displayName = "Avatar Health Sheet",
            relativeFilePath = "AvatarHealthSheet.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            content = { host ->
                AvatarHealthSheet(
                    host = host,
                    onResetSkeleton = {},
                    onClose = {},
                )
            },
        ),
        // 04. BuildStudioBulkContentPermissionsSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "build_studio_bulk_content_permissions_sheet",
            displayName = "Build Studio Bulk Content Permissions Sheet",
            relativeFilePath = "BuildStudioBulkContentPermissionsSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "build_bulk_content_permissions_sheet",
            rendersAsDialog = true,
            content = { _ ->
                BuildStudioBulkContentPermissionsSheet(
                    objectName = "Ahern Plaza Kiosk",
                    totalLinksetPrims = 4,
                    modifiableLinksetPrimCount = 3,
                    canMutate = true,
                    applying = false,
                    progress = null,
                    result = null,
                    onApply = {},
                    onCancelApply = {},
                    onDismiss = {},
                )
            },
        ),
        // 04b. BuildStudioScriptRecompileSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "build_studio_script_recompile_sheet",
            displayName = "Build Studio Bulk Script Recompile Sheet",
            relativeFilePath = "BuildStudioScriptRecompileSheet.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { host ->
                BuildStudioBulkScriptRecompileSheet(
                    scriptItems = listOf(OverlayFixtureFactory.sampleTaskScriptItem()),
                    objId = OverlayFixtureFactory.OBJECT_ID,
                    boxName = "Ahern Plaza Kiosk",
                    session = host.session,
                    isConnected = true,
                    disconnectedMsg = "Disconnected",
                    onStatus = { _, _ -> },
                    onDismiss = {},
                )
            },
        ),
        // 05. BuildStudioSheet.kt (catalog)
        catalogBacked("BuildStudioSheet.kt"),
        // 06. BuyLandModal.kt (catalog)
        catalogBacked("BuyLandModal.kt"),
        // 06b. CameraColorEyedropperDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "camera_color_eyedropper_dialog",
            displayName = "Camera Color Eyedropper Dialog",
            relativeFilePath = "CameraColorEyedropperDialog.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                CameraColorEyedropperDialog(
                    hasCameraHardware = true,
                    cameraPermissionGranted = false,
                    cameraPermissionDenied = true,
                    onRequestCameraPermission = {},
                    onColorSelected = {},
                    onDismiss = {},
                )
            },
        ),
        // 07. CameraTextureCaptureDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "camera_texture_capture_dialog",
            displayName = "Camera Texture Capture Dialog",
            relativeFilePath = "CameraTextureCaptureDialog.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                CameraColorEyedropperDialog(
                    hasCameraHardware = false,
                    cameraPermissionGranted = false,
                    cameraPermissionDenied = false,
                    onRequestCameraPermission = {},
                    onColorSelected = {},
                    onDismiss = {},
                )
            },
        ),
        // 08. ChangeThumbnailSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "change_thumbnail_sheet",
            displayName = "Change Thumbnail Sheet",
            relativeFilePath = "ChangeThumbnailSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                ChangeThumbnailSheet(
                    host = host,
                    target = ChangeThumbnailTarget.OutfitFolder(OverlayFixtureFactory.sampleOutfitFolder()),
                    onDismiss = {},
                    onStatusMessage = { _, _ -> },
                    aisSupportedOverride = true,
                )
            },
        ),
        // 09. CommandPaletteSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "command_palette_sheet",
            displayName = "World Command Palette Sheet",
            relativeFilePath = "CommandPaletteSheet.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rendersAsDialog = true,
            content = { host ->
                WorldCommandPaletteSheet(
                    host = host,
                    onDismiss = {},
                    onDispatchShortcutAction = {},
                )
            },
        ),
        // 10. EepCameraLightingCaptureDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "eep_camera_lighting_capture_dialog",
            displayName = "EEP Camera Lighting Capture Dialog",
            relativeFilePath = "EepCameraLightingCaptureDialog.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { host ->
                EepCameraLightingCaptureDialog(
                    baseDraft = EepDraftState.fromEnvironment(host.session.environment.value),
                    onMatched = {},
                    onDismiss = {},
                )
            },
        ),
        // 11. EepEditorDialog.kt (catalog)
        catalogBacked("EepEditorDialog.kt"),
        // 12. EstateTelehubDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "estate_telehub_dialog",
            displayName = "Estate Telehub Dialog",
            relativeFilePath = "EstateTelehubDialog.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                EstateTelehubDialog(
                    host = host,
                    isConnected = true,
                    canManageEstate = true,
                    disconnectedMsg = "Disconnected",
                    onDismiss = {},
                    onStatus = {},
                )
            },
        ),
        // 13. EstateTopObjectsSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "estate_top_objects_sheet",
            displayName = "Estate Top Objects Sheet",
            relativeFilePath = "EstateTopObjectsSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            shellPolicy = OverlayShellPolicy.WRAPPED_CONTENT_IN_PRODUCTION_SHELL,
            content = { _ ->
                ThemedBottomSheet(
                    onDismissRequest = {},
                    title = "Top Objects",
                    closeTestTag = "estate_top_objects_close_btn",
                    modifier = Modifier.testTag("estate_top_objects_sheet"),
                    scrollableBody = false,
                    compactMinBodyHeight = resolveEstateTopObjectsCompactMinBodyHeight(currentEffectiveFontScale()),
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                ) {
                    EstateTopObjectsContent(
                        reportType = LandStatReportType.TOP_SCRIPTS,
                        reportState = LandStatReportState(),
                        isConnected = true,
                        filterText = "",
                        sortOrder = LandStatSortOrder.SCORE_DESC,
                        activeBeacon = null,
                        onSelectReportType = {},
                        onFilterChange = {},
                        onToggleSortOrder = {},
                        onToggleBeacon = {},
                        onTeleport = {},
                        onRequestReturn = {},
                    )
                }
            },
        ),
        // 14. EventReminderDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "event_reminder_dialog",
            displayName = "Event Reminder Picker Dialog",
            relativeFilePath = "EventReminderDialog.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                EventReminderPickerDialog(
                    draft = CalendarEventDraft(
                        id = "evt-ahern-1",
                        title = "Ahern PBR Lighting Clinic",
                        description = "Live walkthrough of Filament PBR materials.",
                        startTimeUtcMs = OverlayFixtureFactory.BASE_EPOCH_MS + 3_600_000L,
                        endTimeUtcMs = OverlayFixtureFactory.BASE_EPOCH_MS + 7_200_000L,
                        regionName = "Ahern",
                        localX = 128,
                        localY = 128,
                        localZ = 24,
                        slurl = "secondlife://Ahern/128/128/24",
                        webSlurl = "https://maps.secondlife.com/secondlife/Ahern/128/128/24",
                    ),
                    existingReminder = null,
                    onSelectLeadTime = {},
                    onCancelReminder = {},
                    onDismiss = {},
                    hasNotificationPermission = true,
                    canScheduleExactAlarms = true,
                )
            },
        ),
        // 15. ExternalTeleportConfirmDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "external_teleport_confirm_dialog",
            displayName = "External Teleport Confirm Dialog",
            relativeFilePath = "ExternalTeleportConfirmDialog.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            setup = { app ->
                OverlayFixtureFactory.seedBaseHost(app)
                app.host.pendingTeleportPrompt.value = SlurlDestination(
                    region = "Ahern",
                    x = 128,
                    y = 128,
                    z = 24,
                )
            },
            content = { host ->
                ExternalTeleportConfirmDialog(host = host)
            },
        ),
        // 16. FriendDetailSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "friend_detail_sheet",
            displayName = "Friend Detail Sheet",
            relativeFilePath = "FriendDetailSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            shellPolicy = OverlayShellPolicy.WRAPPED_CONTENT_IN_PRODUCTION_SHELL,
            content = { host ->
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                ThemedBottomSheet(
                    onDismissRequest = {},
                    paneTitleText = "Maya Linden",
                    sheetState = sheetState,
                    scrollableBody = false,
                    delegateHeaderFocus = true,
                    compactHeightScrollAdaptive = false,
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                ) {
                    FriendDetailSheetContent(
                        host = host,
                        friend = Friend(
                            id = OverlayFixtureFactory.PARTNER_ID,
                            name = "Maya Linden",
                            rightsGiven = 0,
                            rightsHas = 0,
                            online = true,
                        ),
                        isConnected = true,
                        contacts = emptyList(),
                        contactSetState = ContactSetState(),
                        mutedIds = emptySet(),
                        onClose = {},
                        onOpenProfile = { _, _ -> },
                        onRequestRemoveFriend = {},
                        onOpenSetsManager = {},
                    )
                }
            },
        ),
        // 17. GestureEditorDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "gesture_editor_dialog",
            displayName = "Gesture Editor Dialog",
            relativeFilePath = "GestureEditorDialog.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { host ->
                GestureEditorLoaderDialog(
                    host = host,
                    item = OverlayFixtureFactory.sampleNotecardItem().copy(
                        name = "Wave Hello",
                        assetType = 21,
                        invType = 21,
                    ),
                    onDismiss = {},
                )
            },
        ),
        // 18. InboundShareDestinationSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "inbound_share_destination_sheet",
            displayName = "Inbound Share Destination Sheet",
            relativeFilePath = "InboundShareDestinationSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            setup = { OverlayFixtureFactory.seedInboundShareFixture(it) },
            content = { host ->
                InboundShareDestinationSheet(host = host)
            },
        ),
        // 19. InventoryActionBottomSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "inventory_action_bottom_sheet",
            displayName = "Inventory Action Bottom Sheet",
            relativeFilePath = "InventoryActionBottomSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                InventoryActionBottomSheet(
                    target = InventoryTarget.Item(OverlayFixtureFactory.sampleLandmarkItem()),
                    inv = host.session.inventory.value,
                    host = host,
                    onDismiss = {},
                    onPrimaryLandmarkTeleport = {},
                    onPrimaryReadNotecard = {},
                    onPreviewTexture = {},
                    onEditNotecard = {},
                    onNewNotecard = {},
                    onWearFolderOutfit = { _, _ -> },
                    onRemoveFolderOutfit = {},
                    onOpenAttachmentPicker = {},
                    onOutfitNotice = {},
                    onOutfitError = {},
                    onUnpackBox = {},
                    onRezItem = {},
                    onAddAnimationToAo = {},
                    onCreateSubfolder = {},
                    onRename = {},
                    onMove = {},
                    onCopy = {},
                    onShare = {},
                    onProperties = {},
                    onCreateLink = {},
                    onRestoreFromTrash = {},
                    onMoveToTrash = {},
                    onDeletePermanentlyRequest = {},
                    onEmptyTrashRequest = {},
                    onApplySettingsLocally = {},
                    onApplySettingsToParcelRequest = {},
                    onOpenSettingsInEepEditor = {},
                    onUseSharedEnvironment = {},
                )
            },
        ),
        // 20. InventoryAssetPickerSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "inventory_asset_picker_sheet",
            displayName = "Inventory Asset Picker Sheet",
            relativeFilePath = "InventoryAssetPickerSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                InventoryAssetPickerSheet(
                    host = host,
                    assetType = 0,
                    title = "Choose Texture",
                    onSelect = { _, _ -> },
                    onDismiss = {},
                )
            },
        ),
        // 21. InventoryBulkPermissionsSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "inventory_bulk_permissions_sheet",
            displayName = "Inventory Bulk Permissions Sheet",
            relativeFilePath = "InventoryBulkPermissionsSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                InventoryBulkPermissionsSheet(
                    resolution = BulkPermissionsResolution(
                        selectedFolderCount = 1,
                        eligibleFolderIds = listOf(OverlayFixtureFactory.OUTFIT_FOLDER_ID),
                        editableItems = listOf(
                            OverlayFixtureFactory.sampleTextureItem(),
                            OverlayFixtureFactory.sampleLandmarkItem(),
                        ),
                        skippedReadOnlyCount = 0,
                        hasUnloadedSubtree = false,
                    ),
                    loadingSubtrees = false,
                    subtreeLoadError = null,
                    applying = false,
                    applyProgress = null,
                    onApply = {},
                    onCancelApply = {},
                    onDismiss = {},
                )
            },
        ),
        // 22. InventoryCreateMenuSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "inventory_create_menu_sheet",
            displayName = "Inventory Create Menu Sheet",
            relativeFilePath = "InventoryCreateMenuSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                InventoryCreateMenuBottomSheet(
                    folderId = OverlayFixtureFactory.ROOT_FOLDER_ID,
                    folderName = "My Inventory",
                    initialPage = InventoryCreateMenuPage.ROOT,
                    onDismiss = {},
                    onNewFolder = {},
                    onNewNotecard = {},
                    onNewScript = {},
                    onCreateWearable = { _, _ -> },
                    onUploadLocalAsset = {},
                )
            },
        ),
        // 23. InventoryDestinationFolderPickerDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "inventory_destination_folder_picker_dialog",
            displayName = "Inventory Destination Folder Picker Dialog",
            relativeFilePath = "InventoryDestinationFolderPickerDialog.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                val worldInput = remember { WorldInputController() }
                InventoryDestinationFolderPickerDialog(
                    title = "Move to Folder",
                    inv = host.session.inventory.value,
                    worldInput = worldInput,
                    candidateFolders = listOf(
                        OverlayFixtureFactory.sampleOutfitFolder(),
                        InventoryFolder(
                            id = OverlayFixtureFactory.ROOT_FOLDER_ID,
                            parentId = UUID(0L, 0L),
                            name = "My Inventory",
                            typeDefault = 8,
                            version = 1,
                        ),
                    ),
                    filterTestTag = "inv_dest_filter",
                    onSelectFolder = {},
                    onDismiss = {},
                )
            },
        ),
        // 24. InventoryDialogs.kt
        ConcreteOverlayEntry(
            surfaceId = "inventory_dialogs",
            displayName = "Inventory Properties Sheet",
            relativeFilePath = "InventoryDialogs.kt",
            composableSymbol = "InventoryPropertiesSheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                InventoryPropertiesSheet(
                    item = OverlayFixtureFactory.sampleTextureItem(),
                    inv = host.session.inventory.value,
                    host = host,
                    saving = false,
                    onDismiss = {},
                    onSave = {},
                )
            },
        ),
        // 25. InventoryFilterSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "inventory_filter_sheet",
            displayName = "Inventory Filter Sheet",
            relativeFilePath = "InventoryFilterSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                InventoryFilterSheet(
                    filterState = InventoryFilterState(),
                    selectedAssetTypes = emptySet(),
                    enabled = true,
                    onSelectAssetFilter = {},
                    onToggleExtraAssetType = {},
                    onTogglePermissionFilter = {},
                    onToggleIncludeTrash = {},
                    onToggleDemosOnly = {},
                    onSelectDateDirection = {},
                    onHoursAgoChange = {},
                    onDaysAgoChange = {},
                    onReset = {},
                    onDismiss = {},
                )
            },
        ),
        // 26. InventoryLandmarkInspectorSheet.kt (catalog)
        catalogBacked("InventoryLandmarkInspectorSheet.kt"),
        // 27. InventoryLinkManagerSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "inventory_link_manager_sheet",
            displayName = "Inventory Link Manager Sheet",
            relativeFilePath = "InventoryLinkManagerSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                InventoryLinkManagerSheet(
                    host = host,
                    request = LinkManagerLaunchRequest(),
                    onJumpToLink = {},
                    onDismiss = {},
                )
            },
        ),
        // 28. InventoryMediaPreviewSheet.kt (catalog)
        catalogBacked("InventoryMediaPreviewSheet.kt"),
        // 29. InventorySharePickerSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "inventory_share_picker_sheet",
            displayName = "Inventory Share Picker Sheet",
            relativeFilePath = "InventorySharePickerSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                InventorySharePickerSheet(
                    host = host,
                    target = ViewerHost.InventoryShareTarget(
                        recipientId = OverlayFixtureFactory.PARTNER_ID,
                        recipientName = "Maya Linden",
                    ),
                    onDismiss = {},
                )
            },
        ),
        // 29b. JoinAccountSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "join_account_sheet",
            displayName = "Join Account Sheet",
            relativeFilePath = "JoinAccountSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                JoinAccountSheet(
                    host = host,
                    grid = app.linkpoint.core.login.Grid.AGNI,
                    registerUrl = "https://join.secondlife.com/",
                    onDismiss = {},
                    onJoinComplete = { _, _ -> },
                )
            },
        ),
        // 30. LindenPaymentModal.kt (catalog)
        catalogBacked("LindenPaymentModal.kt"),
        // 31. LocalTexturePickerSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "local_texture_picker_sheet",
            displayName = "Local Texture Picker Sheet",
            relativeFilePath = "LocalTexturePickerSheet.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            setup = { OverlayFixtureFactory.seedLocalTexturePickerFixture(it) },
            content = { host ->
                LocalTexturePickerSheet(
                    host = host,
                    onApplyLocalTexture = { true },
                    onPromoteToUpload = {},
                    onDismiss = {},
                )
            },
        ),
        // 32. LocalTextureSketchpadDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "local_texture_sketchpad_dialog",
            displayName = "Local Texture Sketchpad Dialog",
            relativeFilePath = "LocalTextureSketchpadDialog.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            setup = { OverlayFixtureFactory.seedLocalTexturePickerFixture(it) },
            content = { host ->
                LocalTextureSketchpadDialog(
                    host = host,
                    displayName = "Ahern Banner Draft",
                    initialLocalTextureId = host.session.localTextures.activeEntries.value.firstOrNull()?.id,
                    onBoundLocalTexture = {},
                    onPromoteToUpload = {},
                    onDismiss = {},
                )
            },
        ),
        // 33. LoginModalDialogs.kt
        ConcreteOverlayEntry(
            surfaceId = "login_modal_dialogs",
            displayName = "Login Modal Dialogs",
            relativeFilePath = "LoginModalDialogs.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                LoginModalDialogs(
                    host = host,
                    pendingCrash = null,
                    working = false,
                    startupOverlay = StartupOverlay.NONE,
                    showAppearance = false,
                    onDismissAppearance = {},
                    showLanguagePicker = false,
                    onDismissLanguagePicker = {},
                    showAddGridDialog = false,
                    scannedCustomGridUri = "",
                    scannedCustomGridLabel = "",
                    onApplyScannedInviteCode = {},
                    onDismissAddGrid = {},
                    onAddGrid = { _, _ -> },
                    pendingRemoveAccount = null,
                    onConfirmRemoveAccount = {},
                    onDismissRemoveAccount = {},
                    pendingDeleteGrid = app.linkpoint.core.login.Grid(
                        key = "ahern_dev",
                        label = "Ahern Dev Grid",
                        loginUrl = "https://grid.example.org:8002",
                    ),
                    customGrids = emptyList(),
                    savedAccounts = emptyList(),
                    onConfirmDeleteCustomGrid = {},
                    onDismissDeleteCustomGrid = {},
                )
            },
        ),
        // 34. LslBridgeSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "lsl_bridge_sheet",
            displayName = "LSL Bridge Control Sheet",
            relativeFilePath = "LslBridgeSheet.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            content = { host ->
                LslBridgeControlSheet(
                    host = host,
                    onClose = {},
                )
            },
        ),
        // 35. LslScriptEditorDialog.kt (catalog)
        catalogBacked("LslScriptEditorDialog.kt"),
        // 36. MapScreenDialogs.kt
        ConcreteOverlayEntry(
            surfaceId = "map_screen_dialogs",
            displayName = "Map Screen Dialogs",
            relativeFilePath = "MapScreenDialogs.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                val scope = rememberCoroutineScope()
                val snack = remember { SnackbarHostState() }
                val clipboard = LocalClipboard.current
                val uiState = remember {
                    MapUiState(
                        initialViewport = WorldMapViewport(
                            centerGridX = 1000f,
                            centerGridY = 1000f,
                        ),
                        initialOverlayLayers = WorldMapOverlayLayers(),
                    ).apply {
                        showJumpGridDialog = true
                    }
                }
                MapScreenDialogs(
                    host = host,
                    uiState = uiState,
                    isConnected = true,
                    disconnectedMsg = "Disconnected",
                    scope = scope,
                    snack = snack,
                    clipboard = clipboard,
                    jumpGridXInput = "1000",
                    onJumpGridXInputChange = {},
                    jumpGridYInput = "1000",
                    onJumpGridYInputChange = {},
                )
            },
        ),
        // 37. MediaFilterDialogs.kt
        ConcreteOverlayEntry(
            surfaceId = "media_filter_dialogs",
            displayName = "Media Filter Consent Dialog",
            relativeFilePath = "MediaFilterDialogs.kt",
            composableSymbol = "MediaFilterConsentDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                MediaFilterConsentDialog(
                    prompt = MediaFilterPromptRequest(
                        domain = "media.ahern.example",
                        url = "https://media.ahern.example/stream.mp3",
                        source = MediaFilterSource.PARCEL_MUSIC,
                    ),
                    onDecision = {},
                )
            },
        ),
        // 38. MeshUploadDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "mesh_upload_dialog",
            displayName = "Asset Upload Screen",
            relativeFilePath = "MeshUploadDialog.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            content = { host ->
                AssetUploadScreen(
                    host = host,
                    onClose = {},
                )
            },
        ),
        // 39. MicSoundRecorderDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "mic_sound_recorder_dialog",
            displayName = "Mic Sound Recorder Dialog",
            relativeFilePath = "MicSoundRecorderDialog.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { host ->
                MicSoundRecorderDialog(
                    onRecorded = { _, _ -> },
                    onDismiss = {},
                    host = host,
                )
            },
        ),
        // 40. MyEnvironmentsPickerSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "my_environments_picker_sheet",
            displayName = "My Environments Picker Sheet",
            relativeFilePath = "MyEnvironmentsPickerSheet.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { host ->
                MyEnvironmentsPickerSheet(
                    host = host,
                    onDismiss = {},
                )
            },
        ),
        // 41. NotecardAttachmentPickerSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "notecard_attachment_picker_sheet",
            displayName = "Notecard Attachment Picker Sheet",
            relativeFilePath = "NotecardAttachmentPickerSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                NotecardAttachmentPickerSheet(
                    host = host,
                    onSelectItem = {},
                    onDismiss = {},
                )
            },
        ),
        // 42. NotecardReaderSheet.kt (catalog)
        catalogBacked("NotecardReaderSheet.kt"),
        // 43. ObjectBackupExportDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "object_backup_export_dialog",
            displayName = "Object Backup Export Dialog",
            relativeFilePath = "ObjectBackupExportDialog.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { host ->
                ObjectBackupExportDialog(
                    session = host.session,
                    targetLocalId = 1042L,
                    fallbackName = "Ahern Plaza Kiosk",
                    onDismiss = {},
                )
            },
        ),
        // 44. ObjectBuySheet.kt (catalog)
        catalogBacked("ObjectBuySheet.kt"),
        // 45. OfflineDressingRoomSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "offline_dressing_room_sheet",
            displayName = "Offline Dressing Room Sheet",
            relativeFilePath = "OfflineDressingRoomSheet.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { host ->
                OfflineDressingRoomSheet(
                    host = host,
                    account = OfflineHubAccountOption(
                        gridKey = "secondlife",
                        gridLabel = "Second Life",
                        residentName = "Alex Resident",
                        canonicalScope = "secondlife:alex",
                        legacyAccountKey = "alex",
                    ),
                    entry = OfflineOutfitEntry(
                        folderId = OverlayFixtureFactory.OUTFIT_FOLDER_ID,
                        name = "Evening Explorer",
                        itemCount = 12,
                        isPinned = true,
                        hasThumbnail = false,
                    ),
                    fallbackTitle = "Evening Explorer",
                    isQueuedForNextLogin = false,
                    onQueueForNextLogin = {},
                    onThumbnailSaved = {},
                    onDismiss = {},
                )
            },
        ),
        // 46. OfflineLinearArrayDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "offline_linear_array_dialog",
            displayName = "Offline Linear Array Dialog",
            relativeFilePath = "OfflineLinearArrayDialog.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                val state = remember { OfflineBuildStudioState() }
                OfflineLinearArrayDialog(
                    state = state,
                    onDismiss = {},
                )
            },
        ),
        // 47. OutfitBomDialogs.kt
        ConcreteOverlayEntry(
            surfaceId = "outfit_bom_dialogs",
            displayName = "Save Outfit Dialog",
            relativeFilePath = "OutfitBomDialogs.kt",
            composableSymbol = "SaveOutfitDialog",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { host ->
                SaveOutfitDialog(
                    host = host,
                    onDismiss = {},
                    onSave = { _, _ -> },
                )
            },
        ),
        // 48. OutfitLookbookSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "outfit_lookbook_sheet",
            displayName = "Outfit Lookbook Sheet",
            relativeFilePath = "OutfitLookbookSheet.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            shellPolicy = OverlayShellPolicy.EXPLICIT_UNWRAPPED_OPT_OUT,
            shellOptOutReason = "Production OutfitLookbookSheet renders an inline ThemedToolPanel whose LazyVerticalGrid only mounts when outfits are non-empty; empty-state card is intentionally non-scrollable.",
            content = { host ->
                OutfitLookbookSheet(
                    host = host,
                    onClose = {},
                )
            },
        ),
        // 49. OxpImportWizardDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "oxp_import_wizard_dialog",
            displayName = "OXP Import Wizard Dialog",
            relativeFilePath = "OxpImportWizardDialog.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { host ->
                OxpImportWizardDialog(
                    session = host.session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                )
            },
        ),
        // 50. ParcelBanDurationDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "parcel_ban_duration_dialog",
            displayName = "Parcel Ban Duration Dialog",
            relativeFilePath = "ParcelBanDurationDialog.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                ParcelBanDurationDialog(
                    residentName = "Griefer Example",
                    onConfirm = {},
                    onDismiss = {},
                    nowEpochSecondsProvider = { OverlayFixtureFactory.BASE_EPOCH_MS / 1000L },
                )
            },
        ),
        // 51. PhototoolsDrawer.kt (catalog)
        catalogBacked("PhototoolsDrawer.kt"),
        // 52. PlacesCreateFolderDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "places_create_folder_dialog",
            displayName = "Places Create Folder Dialog",
            relativeFilePath = "PlacesCreateFolderDialog.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                PlacesCreateFolderDialog(
                    host = host,
                    landmarkTree = LandmarkFolderTree(rootFolderId = OverlayFixtureFactory.ROOT_FOLDER_ID),
                    isConnected = true,
                    newFolderNameInput = "Scenic Views",
                    onNewFolderNameChange = {},
                    newFolderParentId = OverlayFixtureFactory.ROOT_FOLDER_ID,
                    onNewFolderParentChange = {},
                    disconnectedMsg = "Disconnected",
                    onDismiss = {},
                    onFolderExpanded = {},
                    onStatus = { _, _ -> },
                )
            },
        ),
        // 53. PlacesCreateLandmarkDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "places_create_landmark_dialog",
            displayName = "Places Create Landmark Dialog",
            relativeFilePath = "PlacesCreateLandmarkDialog.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                PlacesCreateLandmarkDialog(
                    host = host,
                    landmarkTree = LandmarkFolderTree(rootFolderId = OverlayFixtureFactory.ROOT_FOLDER_ID),
                    isConnected = true,
                    createNameInput = "Ahern Pavilion",
                    onCreateNameChange = {},
                    createDescInput = "Sunset viewpoint over the plaza",
                    onCreateDescChange = {},
                    createPinToFavorites = true,
                    onCreatePinChange = {},
                    createTargetFolderId = OverlayFixtureFactory.ROOT_FOLDER_ID,
                    onCreateTargetFolderChange = {},
                    disconnectedMsg = "Disconnected",
                    createdMsg = "Created",
                    createdPinnedMsg = "Pinned",
                    createFailedMsg = "Failed",
                    onDismiss = {},
                    onFolderExpanded = {},
                    onStatus = { _, _ -> },
                )
            },
        ),
        // 54. PlacesDrawer.kt (catalog)
        catalogBacked("PlacesDrawer.kt"),
        // 55. PlacesMoveLandmarkDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "places_move_landmark_dialog",
            displayName = "Places Move Landmark Dialog",
            relativeFilePath = "PlacesMoveLandmarkDialog.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                PlacesMoveLandmarkDialog(
                    host = host,
                    targetItem = OverlayFixtureFactory.sampleLandmarkItem(),
                    landmarkTree = LandmarkFolderTree(rootFolderId = OverlayFixtureFactory.ROOT_FOLDER_ID),
                    isConnected = true,
                    disconnectedMsg = "Disconnected",
                    onDismiss = {},
                    onFolderExpanded = {},
                    onStatus = { _, _ -> },
                )
            },
        ),
        // 56. PoserDrawer.kt (catalog)
        catalogBacked("PoserDrawer.kt"),
        // 57. PostDisconnectChatSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "post_disconnect_chat_sheet",
            displayName = "Post Disconnect Chat Sheet",
            relativeFilePath = "PostDisconnectChatSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            content = { host ->
                PostDisconnectChatSheet(
                    host = host,
                    notice = DisconnectNotice(
                        reason = "Region restarting for scheduled maintenance",
                        regionName = "Ahern",
                        timestampMs = OverlayFixtureFactory.BASE_EPOCH_MS,
                    ),
                    reconnectLabel = "Reconnect to Ahern",
                    canReconnect = true,
                    onDismiss = {},
                    onReconnect = {},
                )
            },
        ),
        // 58. PreTeleportReadinessSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "pre_teleport_readiness_sheet",
            displayName = "Pre-Teleport Readiness Sheet",
            relativeFilePath = "PreTeleportReadinessSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            shellPolicy = OverlayShellPolicy.WRAPPED_CONTENT_IN_PRODUCTION_SHELL,
            content = { _ ->
                ThemedBottomSheet(
                    onDismissRequest = {},
                    paneTitleText = "Crowded Region",
                    scrollableBody = false,
                    compactHeightScrollAdaptive = false,
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                    modifier = Modifier.testTag("pre_teleport_readiness_sheet"),
                ) {
                    PreTeleportReadinessSheetContent(
                        prompt = PreTeleportReadinessPrompt(
                            request = PreTeleportRequest(
                                displayTitle = "Ahern Commons",
                                regionName = "Ahern",
                                x = 128,
                                y = 128,
                                z = 24,
                                origin = PreTeleportOrigin.TELEPORT_SCREEN,
                                executeTeleport = {},
                            ),
                            regionName = "Ahern",
                            displayTitle = "Ahern Commons",
                            x = 128,
                            y = 128,
                            z = 24,
                            agentCount = 46,
                            rating = null,
                            crowdLevel = CrowdReadinessLevel.CROWDED,
                            deviceTier = DeviceTier.STANDARD,
                            thresholds = CrowdReadinessThresholds(busyAtAgents = 20, crowdedAtAgents = 40),
                        ),
                        onSafeArrival = {},
                        onTeleportNormally = {},
                        onSkipAndRetryLater = {},
                        onCancel = {},
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                    )
                }
            },
        ),
        // 59. ProfileExtrasDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "profile_extras_dialog",
            displayName = "Profile Extras Dialog",
            relativeFilePath = "ProfileExtrasDialog.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                ProfileExtrasDialog(
                    host = host,
                    id = OverlayFixtureFactory.PARTNER_ID,
                    name = "Maya Linden",
                    onDismiss = {},
                )
            },
        ),
        // 60. ProfileSocialSheets.kt
        ConcreteOverlayEntry(
            surfaceId = "profile_social_sheets",
            displayName = "Remove Friend Confirmation Dialog",
            relativeFilePath = "ProfileSocialSheets.kt",
            composableSymbol = "RemoveFriendConfirmationDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                RemoveFriendConfirmationDialog(
                    friendName = "Maya Linden",
                    isConnected = true,
                    onConfirmRemove = {},
                    onDismiss = {},
                )
            },
        ),
        // 61. ProtectedFoldersSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "protected_folders_sheet",
            displayName = "Protected Folders Sheet",
            relativeFilePath = "ProtectedFoldersSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            setup = { OverlayFixtureFactory.seedProtectedFoldersFixture(it) },
            content = { host ->
                ProtectedFoldersSheet(
                    inv = host.session.inventory.value,
                    onOpenFolder = {},
                    onUnprotectFolder = {},
                    onDismiss = {},
                )
            },
        ),
        // 61a. InventoryHygieneSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "inventory_hygiene_sheet",
            displayName = "Inventory Hygiene Sheet",
            relativeFilePath = "InventoryHygieneSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "inventory_hygiene_sheet",
            rendersAsDialog = true,
            content = { host ->
                InventoryHygieneSheet(
                    host = host,
                    inv = host.session.inventory.value,
                    crawlProgress = host.session.inventoryCrawlProgress.value,
                    isConnected = true,
                    isMutationBusy = false,
                    onJumpToFolder = {},
                    onJumpToItem = {},
                    onTrashTargetsWithUndo = { _, _ -> },
                    onDismiss = {},
                )
            },
        ),
        // 61b. ProxySettingsSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "proxy_settings_sheet",
            displayName = "Proxy Settings Sheet",
            relativeFilePath = "ProxySettingsSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "proxy_settings_sheet",
            rendersAsDialog = true,
            content = { host ->
                ProxySettingsSheet(
                    host = host,
                    onDismiss = {},
                )
            },
        ),
        // 62. QuickPrefsDrawer.kt (catalog)
        catalogBacked("QuickPrefsDrawer.kt"),
        // 63. ReportAbuseDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "report_abuse_dialog",
            displayName = "Report Abuse Dialog",
            relativeFilePath = "ReportAbuseDialog.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                ReportAbuseDialog(
                    host = host,
                    target = ViewerHost.AbuseReportTarget(
                        abuserId = OverlayFixtureFactory.PARTNER_ID,
                        abuserName = "Example Resident",
                        regionName = "Ahern",
                        position = Vec3(128f, 128f, 24f),
                    ),
                    onDismiss = {},
                )
            },
        ),
        // 64. RezStudioPlanWizardDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "rez_studio_plan_wizard_dialog",
            displayName = "Rez Studio Plan Wizard Dialog",
            relativeFilePath = "RezStudioPlanWizardDialog.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { host ->
                RezStudioPlanWizardDialog(
                    session = host.session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                )
            },
        ),
        // 65. ScriptDebugConsoleSheet.kt (catalog)
        catalogBacked("ScriptDebugConsoleSheet.kt"),
        // 66. SellLandModal.kt (catalog)
        catalogBacked("SellLandModal.kt"),
        // 67. ShapeXmlImportPreviewSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "shape_xml_import_preview_sheet",
            displayName = "Shape XML Import Preview Sheet",
            relativeFilePath = "ShapeXmlImportPreviewSheet.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                ShapeXmlImportPreviewSheet(
                    preview = ShapeImportDiffPreview(
                        fileName = "ahern_avatar_shape.xml",
                        archetypeName = "Default Shape",
                        importedParams = mapOf(33 to 0.55f),
                        changedByCategory = emptyMap(),
                        totalChangedCount = 1,
                        unchangedCount = 42,
                        skippedNonShapeCount = 0,
                        sexChanges = false,
                        beforeIsMale = false,
                        afterIsMale = false,
                        wornShapeModifiable = true,
                    ),
                    onDismiss = {},
                    onApply = {},
                )
            },
        ),
        // 68. SharedMediaSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "shared_media_sheet",
            displayName = "Shared Media Sheet",
            relativeFilePath = "SharedMediaSheet.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { host ->
                SharedMediaSheet(
                    host = host,
                    hit = OverlayFixtureFactory.samplePickHit(),
                    initialFaceIndex = 0,
                    onFocusCamera = {},
                    onDismiss = {},
                )
            },
        ),
        // 69. SnapshotPreviewSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "snapshot_preview_sheet",
            displayName = "Snapshot Preview Sheet",
            relativeFilePath = "SnapshotPreviewSheet.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { host ->
                SnapshotPreviewSheet(
                    host = host,
                    rawBitmap = null,
                    selectedFormat = SnapshotFormat.JPEG,
                    selectedResolution = SnapshotResolution.NATIVE,
                    hideHudBeforeCapture = false,
                    retaking = false,
                    onSelectFormat = {},
                    onSelectResolution = {},
                    onHideHudBeforeCaptureChange = {},
                    onRetake = {},
                    onDismiss = {},
                )
            },
        ),
        // 70. TeleportRecoverySheet.kt
        ConcreteOverlayEntry(
            surfaceId = "teleport_recovery_sheet",
            displayName = "Teleport Recovery Sheet",
            relativeFilePath = "TeleportRecoverySheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            shellPolicy = OverlayShellPolicy.EXPLICIT_UNWRAPPED_OPT_OUT,
            shellOptOutReason = "Production TeleportRecoverySheet renders an inline recovery card inside TeleportScreen's scrollable column rather than a modal bottom sheet.",
            content = { _ ->
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                    paneContentAlignment = Alignment.TopCenter,
                    paneTestTag = "teleport_recovery_sheet_hinge_pane",
                    modifier = Modifier.fillMaxSize(),
                ) {
                    TeleportRecoverySheet(
                        teleport = TeleportSessionState(
                            active = true,
                            destination = "Ahern (128, 128, 24)",
                            regionName = "Ahern",
                            phase = TeleportPhase.FAILED,
                            stepPercent = 60,
                            statusText = "Region handshake timed out",
                            error = "Simulator did not acknowledge arrival in time.",
                            startedAt = OverlayFixtureFactory.BASE_EPOCH_MS,
                        ),
                        accountMaturity = AccountMaturityState(),
                        hideLocation = false,
                        canSkipAndRetryLater = true,
                        onRetry = {},
                        onTeleportHome = {},
                        onDismiss = {},
                        onCancelAutoRetry = {},
                        onRaiseMaturityAndRetry = {},
                        onOpenMaturitySettings = {},
                        onSkipAndRetryLater = {},
                    )
                }
            },
        ),
        // 70b. TextureConsoleSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "texture_console_sheet",
            displayName = "Texture Console Sheet",
            relativeFilePath = "TextureConsoleSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "texture_console_sheet",
            rendersAsDialog = true,
            content = { _ ->
                TextureConsoleSheet(
                    snapshot = TextureConsoleSnapshot(
                        entries = listOf(
                            TextureConsoleEntry(
                                id = OverlayFixtureFactory.TEXTURE_ITEM_ID,
                                width = 1024,
                                height = 1024,
                                targetMaxDimension = 1024,
                                streamState = TextureConsoleStreamState.POOLED_FULL,
                                priorityTier = TextureConsoleEntry.TIER_SELF_AVATAR,
                                distanceMeters = 2.4f,
                                isPreviewMip = false,
                                residentGpuBytes = 4L * 1024L * 1024L,
                            ),
                            TextureConsoleEntry(
                                id = OverlayFixtureFactory.OBJECT_ID,
                                width = 256,
                                height = 256,
                                targetMaxDimension = 512,
                                streamState = TextureConsoleStreamState.STREAMING,
                                priorityTier = 2,
                                distanceMeters = 18.5f,
                                isPreviewMip = true,
                                residentGpuBytes = 256L * 1024L,
                            ),
                        ),
                        totalResidentCount = 2,
                        totalTrackedCount = 2,
                        totalResidentGpuBytes = 4L * 1024L * 1024L + 256L * 1024L,
                        truncated = false,
                    ),
                    trackedGpuMb = 48,
                    vramBudgetMb = 256,
                    assetTelemetry = null,
                    streamerStats = TextureStreamerTelemetry(
                        queuedCount = 1,
                        activeCount = 1,
                        readyForGpuCount = 2,
                        readyForGpuBytes = 4L * 1024L * 1024L,
                        asyncStreamsCompleted = 14L,
                    ),
                    isFrozen = true,
                    onToggleFreeze = {},
                    onEvictTexture = {},
                    onDismiss = {},
                )
            },
        ),
        // 71. UriGroupInspectorDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "uri_group_inspector_dialog",
            displayName = "URI Group Inspector Dialog",
            relativeFilePath = "UriGroupInspectorDialog.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            setup = { OverlayFixtureFactory.seedGroupInspector(it) },
            content = { host ->
                UriGroupInspectorDialog(host = host)
            },
        ),
        // 72. UriParcelInspectorDialog.kt (catalog)
        catalogBacked("UriParcelInspectorDialog.kt"),
        // 73. ViewerUriActionSheets.kt
        ConcreteOverlayEntry(
            surfaceId = "viewer_uri_action_sheets",
            displayName = "Viewer URI Action Confirm Sheet",
            relativeFilePath = "ViewerUriActionSheets.kt",
            composableSymbol = "UriAgentActionConfirmSheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                UriAgentActionConfirmSheet(
                    prompt = PendingUriAgentAction(
                        agentId = OverlayFixtureFactory.PARTNER_ID,
                        verb = ViewerAgentVerb.OFFER_TELEPORT,
                        sourceLabel = "Local Chat",
                    ),
                    targetName = "Maya Linden",
                    currentLocationLabel = "Ahern (128, 128, 24)",
                    onDismiss = {},
                    onConfirm = {},
                )
            },
        ),
        // 73b. ViewportColorLoupeDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "viewport_color_loupe_dialog",
            displayName = "Viewport Color Loupe Dialog",
            relativeFilePath = "ViewportColorLoupeDialog.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                val snapshot = remember {
                    Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
                        eraseColor(android.graphics.Color.rgb(64, 128, 192))
                    }
                }
                ViewportColorLoupeDialog(
                    snapshotBitmap = snapshot,
                    onColorSelected = {},
                    onDismiss = {},
                    recycleOnDispose = false,
                )
            },
        ),
        // 74. WardrobeLayerPickerSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "wardrobe_layer_picker_sheet",
            displayName = "Wardrobe Layer Picker Sheet",
            relativeFilePath = "WardrobeLayerPickerSheet.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            setup = { OverlayFixtureFactory.seedWardrobeLayerPickerFixture(it) },
            content = { host ->
                WardrobeLayerPickerSheet(
                    host = host,
                    initialSlot = null,
                    initialCategory = LayerManagerCategory.CLOTHING,
                    wornWearableIds = emptySet(),
                    attachedIds = emptySet(),
                    onWearItem = { _, _ -> },
                    onDismiss = {},
                    filterDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
                )
            },
        ),
        // AlphaBodyMapSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "alpha_body_map_sheet",
            displayName = "Alpha Body Map Sheet",
            relativeFilePath = "AlphaBodyMapSheet.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { host ->
                AlphaBodyMapSheet(
                    host = host,
                    onDismiss = {},
                    initialState = AlphaBodyMapState(
                        hiddenZones = setOf(
                            AlphaBodyZone.UPPER_ARM_L,
                            AlphaBodyZone.UPPER_ARM_R,
                            AlphaBodyZone.FOOT_L,
                            AlphaBodyZone.FOOT_R,
                        ),
                    ),
                    previewDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
                    onPushAlphaPreviewMasks = {},
                    onClearAlphaPreviewMasks = {},
                )
            },
        ),
        // 75. WorldActionSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "world_action_sheet",
            displayName = "World Action Sheet",
            relativeFilePath = "WorldActionSheet.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rendersAsDialog = true,
            content = { host ->
                WorldActionSheet(
                    host = host,
                    hit = OverlayFixtureFactory.samplePickHit(),
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onDismiss = {},
                )
            },
        ),
        // 76. WorldAoDrawer.kt (catalog)
        catalogBacked("WorldAoDrawer.kt"),
        // 77. WorldCameraControlsSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "world_camera_controls_sheet",
            displayName = "World Camera Controls Sheet",
            relativeFilePath = "WorldCameraControlsSheet.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            shellPolicy = OverlayShellPolicy.WRAPPED_CONTENT_IN_PRODUCTION_SHELL,
            content = { host ->
                val renderer = remember { FakeWorldRenderEngine() }
                val pitchUp = remember { MutableInteractionSource() }
                val pitchDown = remember { MutableInteractionSource() }
                val zoomOut = remember { MutableInteractionSource() }
                val zoomIn = remember { MutableInteractionSource() }
                HingeSafeModalFrame(
                    paneContentAlignment = Alignment.BottomCenter,
                    fillWindowWhenUnconstrained = false,
                    paneTestTag = "hinge_safe_world_camera_controls_pane",
                ) {
                    ThemedToolPanel(
                        title = "Camera Controls",
                        accentColor = MaterialTheme.colorScheme.primary,
                        onClose = {},
                        playCloseSound = false,
                        closeTestTag = "world_cam_sheet_close",
                        scrollableBody = true,
                        embeddedInSheet = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("world_cam_bottom_sheet"),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("world_camera_controls_panel"),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            WorldCameraControlsSheetContent(
                                host = host,
                                renderer = renderer,
                                camMode = CameraMode.ORBIT,
                                savedCameraBookmarks = emptyList(),
                                savedCustomSnap = null,
                                onSavedCustomSnapChange = {},
                                pitchUpInteraction = pitchUp,
                                pitchDownInteraction = pitchDown,
                                zoomOutInteraction = zoomOut,
                                zoomInInteraction = zoomIn,
                                localHoverHeight = 0f,
                            )
                        }
                    }
                }
            },
        ),
        // 78. WorldGesturesSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "world_gestures_sheet",
            displayName = "World Gestures Sheet",
            relativeFilePath = "WorldGesturesSheet.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            content = { host ->
                WorldGesturesSheet(
                    host = host,
                    onOpenManager = {},
                    onClose = {},
                )
            },
        ),
        // 79. WorldMapLegendSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "world_map_legend_sheet",
            displayName = "World Map Legend Sheet",
            relativeFilePath = "WorldMapLegendSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                WorldMapLegendSheet(
                    layers = WorldMapOverlayLayers(),
                    onUpdateLayers = {},
                    onReset = {},
                    onDismiss = {},
                )
            },
        ),
        // 80. WorldMapPhotoMemorySheet.kt
        ConcreteOverlayEntry(
            surfaceId = "world_map_photo_memory_sheet",
            displayName = "World Map Photo Memory Sheet",
            relativeFilePath = "WorldMapPhotoMemorySheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                WorldMapPhotoMemorySheet(
                    pin = WorldMapPhotoMemoryPin(
                        gridX = 1000,
                        gridY = 1000,
                        regionName = "Ahern",
                        representativeX = 128,
                        representativeY = 128,
                        representativeZ = 24,
                        entries = listOf(
                            SnapshotJournalEntry(
                                id = OverlayFixtureFactory.TEXTURE_ITEM_ID,
                                contentUri = "content://linkpoint/snapshots/ahern_01.jpg",
                                fileName = "ahern_01.jpg",
                                format = "JPEG",
                                is360Panorama = false,
                                capturedAtEpochMs = OverlayFixtureFactory.BASE_EPOCH_MS,
                                regionName = "Ahern",
                                parcelName = "Ahern Commons",
                                x = 128,
                                y = 128,
                                z = 24,
                                gridX = 1000,
                                gridY = 1000,
                                slurl = "secondlife://Ahern/128/128/24",
                            ),
                        ),
                    ),
                    accountScope = "secondlife:alex",
                    journalStore = host.snapshotJournalStore,
                    onTeleport = {},
                    onCopySlurl = {},
                    onRemoveEntry = {},
                    onDismiss = {},
                )
            },
        ),
        // 81. WorldTargetPickerSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "world_target_picker_sheet",
            displayName = "World Target Picker Sheet",
            relativeFilePath = "WorldTargetPickerSheet.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rendersAsDialog = true,
            shellPolicy = OverlayShellPolicy.WRAPPED_CONTENT_IN_PRODUCTION_SHELL,
            content = { _ ->
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                ThemedBottomSheet(
                    onDismissRequest = {},
                    paneTitleText = "Nearby Targets",
                    sheetState = sheetState,
                    delegateHeaderFocus = true,
                    compactHeightScrollAdaptive = false,
                    archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
                    modifier = Modifier.testTag("world_active_tool_sheet"),
                ) {
                    WorldTargetPickerSheetContent(
                        entries = listOf(
                            TargetPickerEntry(
                                localId = 1042L,
                                fullId = OverlayFixtureFactory.OBJECT_ID,
                                displayName = "Ahern Plaza Kiosk",
                                isAvatar = false,
                                distanceMeters = 4.2f,
                                worldPos = Vec3(128f, 128f, 24f),
                                primCount = 4,
                                isScripted = true,
                            ),
                            TargetPickerEntry(
                                localId = 1043L,
                                fullId = OverlayFixtureFactory.PARTNER_ID,
                                displayName = "Mira Solis",
                                isAvatar = true,
                                distanceMeters = 6.8f,
                                worldPos = Vec3(132f, 126f, 24f),
                            ),
                        ),
                        selectedFilter = TargetPickerFilter.ALL,
                        onSelectFilter = {},
                        onSelectEntry = {},
                        onOpenAreaSearch = {},
                        onClose = {},
                        embeddedInSheet = true,
                    )
                }
            },
        ),
        // 82. WorldToolsMenuSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "world_tools_menu_sheet",
            displayName = "World Tools Menu Sheet",
            relativeFilePath = "WorldToolsMenuSheet.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rendersAsDialog = true,
            shellPolicy = OverlayShellPolicy.WRAPPED_CONTENT_IN_PRODUCTION_SHELL,
            content = { _ ->
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                ThemedBottomSheet(
                    onDismissRequest = {},
                    title = "World Tools",
                    sheetState = sheetState,
                    onClose = {},
                    closeTestTag = "world_tools_close_button",
                    scrollableBody = true,
                    archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
                    modifier = Modifier.testTag("world_tools_drawer"),
                ) {
                    WorldToolsMenuSheetContent(
                        avatarPoseEnabled = false,
                        aoEnabled = true,
                        aoSlotShortLabel = "Walk",
                        activeTool = ActiveWorldTool.NONE,
                        miniMapVisible = true,
                        quickTouch = false,
                        statsVisible = false,
                        pictureInPictureEnabled = false,
                        developerMode = false,
                        diagnosticPickMode = false,
                        rlvaEnabled = false,
                        rlvaRestrictionsCount = 0,
                        lovenseEnabled = false,
                        lovensePanicStopped = false,
                        mcpActiveOrKilled = false,
                        recentTeleports = emptyList(),
                        canTeleportNow = true,
                        rlvaTeleportBlocked = false,
                        isOffline = false,
                        onSelectTool = {},
                        onToggleMiniMap = {},
                        onToggleQuickTouch = {},
                        onTogglePictureInPicture = {},
                        onToggleStats = {},
                        onToggleDiagnosticPick = {},
                        onPanicStopLovense = {},
                        onTriggerMcpKillSwitch = {},
                        onOpenMoreDestination = {},
                        onOpenAreaSearch = {},
                        onOpenDiagnosticsMore = {},
                        onTeleportHistoryEntry = {},
                        onOpenFullTeleportHistory = {},
                        onClose = {},
                        onHapticChipTap = {},
                    )
                }
            },
        ),
        // 83. WorldWornHudSheets.kt
        ConcreteOverlayEntry(
            surfaceId = "world_worn_hud_sheets",
            displayName = "World Worn HUD Sheet",
            relativeFilePath = "WorldWornHudSheets.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rendersAsDialog = true,
            content = { host ->
                val ctx = LocalContext.current
                val renderer = remember { FakeWorldRenderEngine() }
                WorldWornHudSheet(
                    host = host,
                    renderer = renderer,
                    ctx = ctx,
                    connectionState = ConnectionState.CONNECTED,
                    surfaceViewHeightPx = 1280,
                    wornHuds = listOf(
                        HudOption(
                            localId = 2001L,
                            pointId = 31,
                            label = "Ahern AO HUD",
                            pointName = "Center 2",
                            fullId = OverlayFixtureFactory.OBJECT_ID,
                        ),
                    ),
                    visibleHudIds = listOf(2001L),
                    detachedSessionHuds = emptyList(),
                    hudScalePercent = 100,
                    performHaptic = {},
                    onDetachedSessionHudsChanged = {},
                    onSyncHudState = {},
                    onHideAllHuds = {},
                    onOpenScaleAndPadding = {},
                    onOpenHudMediaTarget = {},
                    onStartEditingHud = {},
                    onDismiss = {},
                )
            },
        ),
        // 84. WornAttachmentActionSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "worn_attachment_action_sheet",
            displayName = "Worn Attachment Action Sheet",
            relativeFilePath = "WornAttachmentActionSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                WornAttachmentActionSheet(
                    entry = MergedWornAttachment(
                        key = "att-2001",
                        name = "Ahern Explorer Satchel",
                        localId = 2001L,
                        attachmentPoint = 5,
                        testTagId = "att_2001",
                    ),
                    slotLabel = "Spine",
                    fallbackSlotLabel = "Attachment",
                    liveLocalId = 2001L,
                    isConnected = true,
                    isOutfitMutationBusy = false,
                    onDismiss = {},
                    onTouch = {},
                    onEditInBuildStudio = {},
                    onAttachTo = {},
                    onFindOriginal = {},
                    onTakeOff = {},
                )
            },
        ),
        // 85. components/ConfirmDestructiveDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "confirm_destructive_dialog",
            displayName = "Confirm Destructive Dialog",
            relativeFilePath = "components/ConfirmDestructiveDialog.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                ConfirmDestructiveDialog(
                    title = "Delete Outfit Folder?",
                    message = "This permanently removes Evening Explorer and its links from Trash.",
                    confirmLabel = "Delete",
                    onConfirm = {},
                    onDismiss = {},
                )
            },
        ),
        // 86. crystal/TeleportModalSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "teleport_modal_sheet",
            displayName = "Teleport Modal Sheet",
            relativeFilePath = "crystal/TeleportModalSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            shellPolicy = OverlayShellPolicy.WRAPPED_CONTENT_IN_PRODUCTION_SHELL,
            content = { _ ->
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                    paneContentAlignment = Alignment.TopCenter,
                    paneTestTag = "teleport_banner_overlay_pane",
                    modifier = Modifier.fillMaxSize(),
                ) {
                    TeleportModalSheetContent(
                        teleport = TeleportSessionState(
                            active = true,
                            destination = "Ahern (128, 128, 24)",
                            regionName = "Ahern",
                            phase = TeleportPhase.CONTACTING,
                            stepPercent = 55,
                            statusText = "Establishing region circuit…",
                            startedAt = OverlayFixtureFactory.BASE_EPOCH_MS,
                        ),
                        onRetry = {},
                        onRetryHome = {},
                        onCancel = {},
                        reducedMotion = true,
                        maxHeightDp = 320.dp,
                    )
                }
            },
        ),
        // 87. lens/VisualLensSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "visual_lens_sheet",
            displayName = "Visual Lens Sheet",
            relativeFilePath = "lens/VisualLensSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                    paneContentAlignment = Alignment.BottomCenter,
                    paneTestTag = "visual_lens_sheet_hinge_pane",
                    modifier = Modifier.fillMaxSize(),
                ) {
                    VisualLensSheet(
                        title = "Visual Lens",
                        scanState = VisualLensScanState.Content(
                            result = VisualLensScanResult(
                                extractedText = "Ahern Welcome Hub · Open Sandbox",
                                qrPayloads = emptyList(),
                                actionItems = emptyList(),
                                sourceKind = VisualLensSourceKind.VIEWPORT_CROP,
                            ),
                        ),
                        translationState = VisualLensTranslationState.Idle,
                        canSwitchToPrimTexture = false,
                        statusNotice = null,
                        onSwitchToViewportCrop = {},
                        onSwitchToPrimTexture = {},
                        onRetryScan = {},
                        onRecaptureViewport = {},
                        onActionItemClick = {},
                        onCopyText = {},
                        onShareText = {},
                        onTranslate = {},
                        onToggleShowOriginal = {},
                        onConfirmModelDownload = {},
                        onDismiss = {},
                    )
                }
            },
        ),
        // 88. poser/PoseCaptureDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "pose_capture_dialog",
            displayName = "Pose Capture Dialog",
            relativeFilePath = "poser/PoseCaptureDialog.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                PoseCaptureDialog(
                    onLandmarksCaptured = { _, _ -> },
                    onDismiss = {},
                    hasCameraHardwareOverride = false,
                    cameraPermissionGrantedOverride = false,
                )
            },
        ),
        // 89. poser/PoserPublishDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "poser_publish_dialog",
            displayName = "Poser Publish Dialog",
            relativeFilePath = "poser/PoserPublishDialog.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                val actions = remember {
                    object : PoserPublishActions {
                        override fun compilePose(options: PoseAnimExportOptions): CompiledPoseAnim = CompiledPoseAnim(
                            animBytes = ByteArray(64),
                            keyframeAnim = KeyframeAnim(
                                version = 1,
                                subVersion = 0,
                                basePriority = 4,
                                duration = 2.0f,
                                emoteName = "",
                                loopInPoint = 0f,
                                loopOutPoint = 2.0f,
                                loop = true,
                                easeInDuration = 0.2f,
                                easeOutDuration = 0.2f,
                                handPose = 0,
                                joints = emptyList(),
                            ),
                            jointCount = 12,
                            priority = 4,
                            loop = true,
                            durationSec = 2.0f,
                        )

                        override suspend fun requestAnimationUploadQuote(
                            name: String,
                            description: String,
                        ): AssetUploadQuote = AssetUploadQuote(
                            assetType = "animation",
                            inventoryType = "animation",
                            assetTypeCode = 20,
                            invTypeCode = 20,
                            folderId = OverlayFixtureFactory.ROOT_FOLDER_ID,
                            name = name,
                            description = description,
                            nextOwnerMask = 0x7FFFFFFF,
                            uploaderUrl = "https://sim.example.org/cap/upload",
                            uploadPrice = 10,
                        )

                        override suspend fun uploadAnimationAsset(
                            name: String,
                            animBytes: ByteArray,
                            description: String,
                            quote: AssetUploadQuote,
                        ): UploadedAssetResult = UploadedAssetResult(
                            assetId = OverlayFixtureFactory.SCRIPT_ITEM_ID,
                            inventoryItemId = OverlayFixtureFactory.SCRIPT_ITEM_ID,
                            folderId = OverlayFixtureFactory.ROOT_FOLDER_ID,
                        )

                        override fun finishPublish(assetId: UUID, playInWorld: Boolean) = Unit
                    }
                }
                PoserPublishDialog(
                    initialName = "Ahern Wave Pose",
                    actions = actions,
                    onDismiss = {},
                    onPublished = { _, _, _ -> },
                )
            },
        ),
        // 90. qr/QrPairingSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "qr_pairing_sheet",
            displayName = "QR Pairing Sheet",
            relativeFilePath = "qr/QrPairingSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                QrPairingSheet(
                    title = "Share Region Invite",
                    qrPayload = "secondlife://Ahern/128/128/24",
                    summaryRows = listOf(
                        QrSummaryRow("Region", "Ahern"),
                        QrSummaryRow("Coordinates", "128, 128, 24"),
                    ),
                    isSensitive = false,
                    copyActionLabel = "Copy SLURL",
                    onCopyClick = {},
                    onDismiss = {},
                )
            },
        ),
        // 91. qr/ResidentPassSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "resident_pass_sheet",
            displayName = "Resident Pass Sheet",
            relativeFilePath = "qr/ResidentPassSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                ResidentPassSheet(
                    agentId = OverlayFixtureFactory.SELF_ID,
                    displayName = "Alex Resident",
                    allowRequestLinden = true,
                    onCopyPayload = { _, _ -> },
                    onDismiss = {},
                )
            },
        ),
        // 92. InspectAvatarAttachmentsSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "inspect_avatar_attachments_sheet",
            displayName = "Inspect Avatar Attachments",
            relativeFilePath = "InspectAvatarAttachmentsSheet.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rendersAsDialog = true,
            content = { host ->
                InspectAvatarAttachmentsSheet(
                    host = host,
                    target = InspectAvatarAttachmentsTarget(
                        avatarId = OverlayFixtureFactory.PARTNER_ID,
                        avatarLocalId = 1L,
                        fallbackDisplayName = "Alex Resident",
                    ),
                    avatarComplexity = null,
                    onDismiss = {},
                )
            },
        ),
        // 93. OfflineStudioOutboxQueueDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "offline_studio_outbox_queue_dialog",
            displayName = "Offline Studio Outbox Queue Dialog",
            relativeFilePath = "OfflineStudioOutboxQueueDialog.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rootTag = "offline_studio_outbox_dialog",
            rendersAsDialog = true,
            content = { _ ->
                OfflineStudioOutboxQueueDialog(
                    initialProjectName = "Ahern Gazebo Prototype",
                    primCount = 12,
                    isQueueing = false,
                    onDismiss = {},
                    onConfirm = {},
                )
            },
        ),
        // 94. ParcelModerationDialogs.kt
        ConcreteOverlayEntry(
            surfaceId = "parcel_moderation_dialogs",
            displayName = "Parcel Moderation Dialogs",
            relativeFilePath = "ParcelModerationDialogs.kt",
            composableSymbol = "ParcelFreezeConfirmDialog",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            rootTag = "parcel_freeze_dialog",
            rendersAsDialog = true,
            content = { _ ->
                ParcelFreezeConfirmDialog(
                    residentName = "Jordan Resident",
                    isConnected = true,
                    testTagPrefix = "parcel_freeze",
                    onFreeze = {},
                    onUnfreeze = {},
                    onDismiss = {},
                )
            },
        ),
        // 95. WardrobeHygieneDrawer.kt
        ConcreteOverlayEntry(
            surfaceId = "wardrobe_hygiene_drawer",
            displayName = "Wardrobe Hygiene Drawer",
            relativeFilePath = "WardrobeHygieneDrawer.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "wardrobe_hygiene_drawer",
            content = { _ ->
                WardrobeHygieneDrawer(
                    report = WardrobeHygieneReport(
                        emptyFolders = listOf(
                            InventoryFolder(
                                id = OverlayFixtureFactory.ROOT_FOLDER_ID,
                                parentId = OverlayFixtureFactory.ROOT_FOLDER_ID,
                                name = "Unused Winter Outfit",
                                typeDefault = -1,
                                version = 1,
                            ),
                        ),
                        isCrawlComplete = true,
                    ),
                    isConnected = true,
                    isCleaning = false,
                    onClose = {},
                    onConfirmCleanBrokenLinks = {},
                    onConfirmDeleteEmptyFolders = {},
                    onConfirmCleanAll = { _, _ -> },
                )
            },
        ),
        // 96. AltMonitorSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "alt_monitor_sheet",
            displayName = "Alt Monitor Sheet",
            relativeFilePath = "AltMonitorSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "alt_monitor_bottom_sheet",
            rendersAsDialog = true,
            content = { host ->
                AltMonitorBottomSheet(
                    host = host,
                    onManageAlts = {},
                    onPromoteAlt = {},
                    onReconnectAlt = { _, _ -> },
                    onDismiss = {},
                )
            },
        ),
        // 97. PostUnpackTriageSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "post_unpack_triage_sheet",
            displayName = "Post-Unpack Triage Sheet",
            relativeFilePath = "PostUnpackTriageSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "post_unpack_triage_sheet",
            rendersAsDialog = true,
            setup = { OverlayFixtureFactory.seedPostUnpackTriageFixture(it) },
            content = { host ->
                PostUnpackTriageSheet(
                    host = host,
                    folderId = OverlayFixtureFactory.UNPACK_TRIAGE_FOLDER_ID,
                    sourceBoxItemId = OverlayFixtureFactory.UNPACK_SOURCE_BOX_ITEM_ID,
                    onDismiss = {},
                    onCompleted = {},
                )
            },
        ),
        // 98. AutoReplaceSettingsDialogHost.kt
        ConcreteOverlayEntry(
            surfaceId = "auto_replace_settings_dialog_host",
            displayName = "Auto-Replace Settings Dialog Host",
            relativeFilePath = "AutoReplaceSettingsDialogHost.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "auto_replace_settings_modal_frame",
            rendersAsDialog = true,
            content = { host ->
                AutoReplaceSettingsDialogHost(
                    host = host,
                    onDismiss = {},
                )
            },
        ),
        // 99. PocketModeCommuterDeck.kt
        ConcreteOverlayEntry(
            surfaceId = "pocket_mode_commuter_deck",
            displayName = "Pocket Mode Commuter Deck",
            relativeFilePath = "PocketModeCommuterDeck.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "pocket_mode_commuter_deck",
            content = { host ->
                PocketModeCommuterDeck(
                    host = host,
                    onOpenRadar = {},
                )
            },
        ),
        // 100. DefaultCreationPermissionsDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "default_creation_permissions_dialog",
            displayName = "Default Creation Permissions Dialog",
            relativeFilePath = "DefaultCreationPermissionsDialog.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rootTag = "default_creation_permissions_dialog",
            rendersAsDialog = true,
            content = { _ ->
                DefaultCreationPermissionsDialog(
                    permissions = DefaultCreationPermissions.DEFAULT,
                    onDismiss = {},
                    onSave = {},
                )
            },
        ),
        // 100b. SpatialPinSheets.kt#SpatialPinDetailSheet
        ConcreteOverlayEntry(
            surfaceId = "spatial_pin_detail_sheet",
            displayName = "Spatial Pin Detail Sheet",
            relativeFilePath = "SpatialPinSheets.kt",
            composableSymbol = "SpatialPinDetailSheet",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "spatial_pin_detail_sheet",
            rendersAsDialog = true,
            content = { _ ->
                SpatialPinDetailSheet(
                    pin = SpatialPin(
                        id = OverlayFixtureFactory.OBJECT_ID,
                        gridScope = "secondlife",
                        regionName = "Ahern",
                        x = 128f,
                        y = 128f,
                        z = 24f,
                        title = "Ahern Fountain Overlook",
                        note = "Great golden-hour lighting for portraits.",
                        category = SpatialPinCategory.PHOTO_SPOT,
                    ),
                    regionPinCount = 3,
                    onSetWaypoint = {},
                    onSharePin = {},
                    onExportRegionPack = {},
                    onEdit = {},
                    onDelete = {},
                    onDismiss = {},
                )
            },
        ),
        // 100c. SpatialPinSheets.kt#SpatialPinEditorSheet
        ConcreteOverlayEntry(
            surfaceId = "spatial_pin_editor_sheet",
            displayName = "Spatial Pin Editor Sheet",
            relativeFilePath = "SpatialPinSheets.kt",
            composableSymbol = "SpatialPinEditorSheet",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "spatial_pin_editor_sheet",
            rendersAsDialog = true,
            content = { _ ->
                SpatialPinEditorSheet(
                    existingPin = SpatialPin(
                        id = OverlayFixtureFactory.OBJECT_ID,
                        gridScope = "secondlife",
                        regionName = "Ahern",
                        x = 128f,
                        y = 128f,
                        z = 24f,
                        title = "Ahern Fountain Overlook",
                        note = "Great golden-hour lighting for portraits.",
                        category = SpatialPinCategory.PHOTO_SPOT,
                        color = SpatialPinColor.CYAN,
                    ),
                    regionName = "Ahern",
                    x = 128f,
                    y = 128f,
                    z = 24f,
                    gridKey = "secondlife",
                    onSave = {},
                    onDismiss = {},
                )
            },
        ),
        // 100d. SpatialPinSheets.kt#UriSpatialPinImportSheet
        ConcreteOverlayEntry(
            surfaceId = "uri_spatial_pin_import_sheet",
            displayName = "URI Spatial Pin Import Sheet",
            relativeFilePath = "SpatialPinSheets.kt",
            composableSymbol = "UriSpatialPinImportSheet",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "uri_spatial_pin_import_sheet",
            rendersAsDialog = true,
            content = { _ ->
                UriSpatialPinImportSheet(
                    pending = PendingSpatialPinImport(
                        pins = listOf(
                            SharedSpatialPinEntry(
                                regionName = "Ahern",
                                x = 128f,
                                y = 128f,
                                z = 24f,
                                title = "Ahern Fountain Overlook",
                                note = "Great golden-hour lighting for portraits.",
                                category = SpatialPinCategory.PHOTO_SPOT,
                                color = SpatialPinColor.CYAN,
                            ),
                        ),
                        packTitle = "Ahern Photo Spots",
                        sourceLabel = "Maya Linden",
                    ),
                    onConfirmImport = {},
                    onDismiss = {},
                )
            },
        ),
        // 100e. ChatEmojiPickerSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "chat_emoji_picker_sheet",
            displayName = "Chat Emoji Picker Sheet",
            relativeFilePath = "ChatEmojiPickerSheet.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "chat_emoji_picker_sheet",
            rendersAsDialog = true,
            content = { _ ->
                ChatEmojiPickerSheet(
                    recentShortcodes = listOf("smile", "thumbs_up", "heart"),
                    onSelectEmoji = {},
                    onDismiss = {},
                )
            },
        ),
        // 100f. LocalMeshManagerSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "local_mesh_manager_sheet",
            displayName = "Local Mesh Manager Sheet",
            relativeFilePath = "LocalMeshManagerSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "local_mesh_manager_sheet",
            rendersAsDialog = true,
            content = { host ->
                LocalMeshManagerSheet(
                    host = host,
                    onDismiss = {},
                    selectedPrimOption = LocalMeshTargetOption(
                        localId = 1001L,
                        displayName = "Wooden Crate",
                    ),
                )
            },
        ),
        // 100g. MaterialEditorDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "material_editor_dialog",
            displayName = "Material Editor Dialog",
            relativeFilePath = "MaterialEditorDialog.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rootTag = "material_editor_dialog",
            rendersAsDialog = true,
            content = { _ ->
                val sampleDraft = MaterialEditorDraft()
                MaterialEditorContent(
                    mode = MaterialEditMode.Create(folderId = OverlayFixtureFactory.OUTFIT_FOLDER_ID),
                    materialName = "Brushed Brass PBR",
                    onMaterialNameChange = {},
                    draft = sampleDraft,
                    baselineDraft = sampleDraft,
                    onDraftChange = {},
                    readOnlyReason = null,
                    canSaveAs = true,
                    loading = false,
                    loadError = null,
                    onRetryLoad = {},
                    saving = false,
                    saveError = null,
                    textureNames = emptyMap(),
                    onBrowseTexture = {},
                    onSave = {},
                    onSaveAs = {},
                    onDismiss = {},
                )
            },
        ),
        // 100h. ParcelBudgetInspectorSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "parcel_budget_inspector_sheet",
            displayName = "Parcel Budget Inspector Sheet",
            relativeFilePath = "ParcelBudgetInspectorSheet.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "parcel_budget_inspector_content",
            content = { host ->
                HingeSafeModalFrame(
                    paneContentAlignment = Alignment.BottomCenter,
                    fillWindowWhenUnconstrained = false,
                    paneTestTag = "hinge_safe_parcel_budget_pane",
                ) {
                    ParcelBudgetInspectorSheet(
                        host = host,
                        onClose = {},
                    )
                }
            },
        ),
        // 100i. RegionDebugConsoleSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "region_debug_console_sheet",
            displayName = "Region Debug Console Sheet",
            relativeFilePath = "RegionDebugConsoleSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "region_debug_console_sheet",
            rendersAsDialog = true,
            content = { _ ->
                RegionDebugConsoleSheet(
                    state = RegionDebugConsoleState(
                        entries = listOf(
                            RegionDebugConsoleEntry(
                                id = 1L,
                                kind = RegionDebugConsoleEntryKind.COMMAND,
                                text = "get region_info",
                                timestampMs = OverlayFixtureFactory.BASE_EPOCH_MS,
                                regionName = "Ahern",
                            ),
                            RegionDebugConsoleEntry(
                                id = 2L,
                                kind = RegionDebugConsoleEntryKind.RESPONSE,
                                text = "Region: Ahern (256x256) FPS: 45.0 Time Dilation: 1.00",
                                timestampMs = OverlayFixtureFactory.BASE_EPOCH_MS + 1_000L,
                                regionName = "Ahern",
                            ),
                        ),
                        commandHistory = listOf("help", "get region_info"),
                        regionName = "Ahern",
                    ),
                    regionName = "Ahern",
                    isConnected = true,
                    canManageEstate = true,
                    capability = RegionDebugConsoleCapability.SIM_CONSOLE_ASYNC,
                    onSendCommand = {},
                    onClear = {},
                    onDismiss = {},
                )
            },
        ),
        // --- Embedded *Ui.kt modal overlays ---
        // 101. BugReportUi.kt#CrashDetectedDialog
        ConcreteOverlayEntry(
            surfaceId = "crash_detected_dialog",
            displayName = "Crash Detected Dialog",
            relativeFilePath = "BugReportUi.kt",
            composableSymbol = "CrashDetectedDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                CrashDetectedDialog(
                    host = host,
                    reportOverride = BugReport(
                        id = "fixture-crash-001",
                        timestampMs = OverlayFixtureFactory.BASE_EPOCH_MS,
                        fingerprint = "fixture-crash-fp",
                        severity = BugReportSeverity.FATAL_CRASH,
                        title = "Unexpected Renderer Shutdown",
                        message = "Filament swapchain lost while switching regions.",
                    ),
                )
            },
        ),
        // 102. BatchTeleportConfirmDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "batch_teleport_confirm_dialog",
            displayName = "Batch Teleport Confirm Dialog",
            relativeFilePath = "BatchTeleportConfirmDialog.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                BatchTeleportConfirmDialog(
                    setName = "Build Team",
                    recipients = listOf(
                        Friend(
                            id = OverlayFixtureFactory.PARTNER_ID,
                            name = "Ariane Resident",
                            online = true,
                            rightsGiven = 0,
                            rightsHas = 0,
                        ),
                    ),
                    resolveDisplayName = { it.name.orEmpty() },
                    onConfirm = { _, _ -> },
                    onDismiss = {},
                    hostSlurl = "https://maps.secondlife.com/secondlife/Ahern/128/128/24",
                )
            },
        ),
        // 103. TeleportMessageDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "teleport_message_dialog",
            displayName = "Teleport Message Dialog",
            relativeFilePath = "TeleportMessageDialog.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                TeleportMessageDialog(
                    recipientName = "Ariane Resident",
                    mode = TeleportMessageMode.OFFER,
                    onConfirm = {},
                    onDismiss = {},
                    isFriend = true,
                )
            },
        ),
        // 104. ContactSetsUi.kt#ContactSetsManagerSheet
        ConcreteOverlayEntry(
            surfaceId = "contact_sets_manager_sheet",
            displayName = "Contact Sets Manager Sheet",
            relativeFilePath = "ContactSetsUi.kt",
            composableSymbol = "ContactSetsManagerSheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                ContactSetsManagerSheet(
                    sets = listOf(
                        ContactSet(
                            id = "set-builders",
                            name = "Build Team",
                            memberIds = listOf(OverlayFixtureFactory.PARTNER_ID.toString()),
                        ),
                    ),
                    friends = listOf(
                        Friend(
                            id = OverlayFixtureFactory.PARTNER_ID,
                            name = "Ariane Resident",
                            online = true,
                            rightsGiven = 0,
                            rightsHas = 0,
                        ),
                    ),
                    onCreateSet = { _, _, _, _ -> },
                    onUpdateSet = { _, _, _, _, _ -> },
                    onDeleteSet = {},
                    onSetMembers = { _, _ -> },
                    onDismiss = {},
                )
            },
        ),
        // 105. FriendsTeleportRallyOverlays.kt
        ConcreteOverlayEntry(
            surfaceId = "teleport_rally_detail_sheet",
            displayName = "Teleport Rally Detail Sheet",
            relativeFilePath = "FriendsTeleportRallyOverlays.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                TeleportRallyDetailSheet(
                    rally = TeleportRallyState(
                        id = OverlayFixtureFactory.OBJECT_ID,
                        title = "Ahern Build Rally",
                        hostRegionName = "Ahern",
                        hostSlurl = "https://maps.secondlife.com/secondlife/Ahern/128/128/24",
                        inviteMessage = "Join us at Ahern Plaza.",
                        startedAtMs = OverlayFixtureFactory.BASE_EPOCH_MS,
                        lastActivityMs = OverlayFixtureFactory.BASE_EPOCH_MS,
                        members = listOf(
                            TeleportRallyMember(
                                agentId = OverlayFixtureFactory.PARTNER_ID,
                                displayName = "Ariane Resident",
                                isOnlineTarget = true,
                                status = TeleportRallyMemberStatus.INVITED,
                                updatedAtMs = OverlayFixtureFactory.BASE_EPOCH_MS,
                            ),
                        ),
                    ),
                    isConnected = true,
                    onResendPending = {},
                    onStartConference = {},
                    onDismissRally = {},
                    onCloseSheet = {},
                )
            },
        ),
        // 106. InventoryTexturePreviewDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "inventory_texture_preview_dialog",
            displayName = "Inventory Texture Preview Dialog",
            relativeFilePath = "InventoryTexturePreviewDialog.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                InventoryTexturePreviewDialog(
                    host = host,
                    item = OverlayFixtureFactory.sampleTextureItem(),
                    onDismiss = {},
                    loadTexture = { null },
                )
            },
        ),
        // 107. NotecardEditorDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "notecard_editor_dialog",
            displayName = "Notecard Editor Dialog",
            relativeFilePath = "NotecardEditorDialog.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { host ->
                NotecardEditorDialog(
                    host = host,
                    mode = NotecardEditMode.Create(folderId = OverlayFixtureFactory.ROOT_FOLDER_ID),
                    onSaved = {},
                    onDismiss = {},
                )
            },
        ),
        // 108. LindenSpendGuardrailUi.kt#SpendGuardrailsConfigDialog
        ConcreteOverlayEntry(
            surfaceId = "spend_guardrails_config_dialog",
            displayName = "Spend Guardrails Config Dialog",
            relativeFilePath = "LindenSpendGuardrailUi.kt",
            composableSymbol = "SpendGuardrailsConfigDialog",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            rendersAsDialog = true,
            content = { host ->
                SpendGuardrailsConfigDialog(
                    host = host,
                    initialConfig = LindenSpendGuardrailConfig(
                        dailyCapLinden = 2500,
                        singlePaymentThresholdLinden = 500,
                    ),
                    onDismiss = {},
                    onSave = {},
                )
            },
        ),
        // 109. NotificationCautionModals.kt#ScriptCautionModal
        ConcreteOverlayEntry(
            surfaceId = "script_caution_modal",
            displayName = "Script Caution Modal",
            relativeFilePath = "NotificationCautionModals.kt",
            composableSymbol = "ScriptCautionModal",
            archetype = OverlayArchetype.COMMERCE_CONFIRMATION_MODAL,
            rendersAsDialog = true,
            content = { _ ->
                ScriptCautionModal(
                    prompt = ScriptPermissionPrompt(
                        taskId = OverlayFixtureFactory.OBJECT_ID,
                        itemId = OverlayFixtureFactory.SCRIPT_ITEM_ID,
                        objectName = "Ahern Vendor Terminal",
                        objectOwner = "Ariane Resident",
                        questions = 0x02,
                        receivedAt = OverlayFixtureFactory.BASE_EPOCH_MS,
                    ),
                    onDeny = {},
                    onGrant = {},
                )
            },
        ),
        // 110. NotificationCautionModals.kt#SimulatorAlertModalDialog
        ConcreteOverlayEntry(
            surfaceId = "simulator_alert_modal_dialog",
            displayName = "Simulator Alert Modal Dialog",
            relativeFilePath = "NotificationCautionModals.kt",
            composableSymbol = "SimulatorAlertModalDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            setup = { OverlayFixtureFactory.seedSimulatorModalAlert(it) },
            content = { host ->
                SimulatorAlertModalDialog(host = host)
            },
        ),
        // 111. NotificationCautionModals.kt#LoadUrlCautionModal
        ConcreteOverlayEntry(
            surfaceId = "load_url_caution_modal",
            displayName = "Load URL Caution Modal",
            relativeFilePath = "NotificationCautionModals.kt",
            composableSymbol = "LoadUrlCautionModal",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            setup = { OverlayFixtureFactory.seedPendingWebLinkModal(it) },
            content = { host ->
                LoadUrlCautionModal(host = host)
            },
        ),
        // 112. NotificationCenterUi.kt#NotificationCenterDrawer
        ConcreteOverlayEntry(
            surfaceId = "notification_center_drawer",
            displayName = "Notification Center Drawer",
            relativeFilePath = "NotificationCenterUi.kt",
            composableSymbol = "NotificationCenterDrawer",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "notification_center_drawer",
            content = { host ->
                NotificationCenterDrawer(
                    host = host,
                    onDismiss = {},
                )
            },
        ),
        // 113. OfflineOutboxUi.kt#OfflineOutboxImReplyDialog
        ConcreteOverlayEntry(
            surfaceId = "offline_outbox_im_reply_dialog",
            displayName = "Offline Outbox IM Reply Dialog",
            relativeFilePath = "OfflineOutboxUi.kt",
            composableSymbol = "OfflineOutboxImReplyDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                OfflineOutboxImReplyDialog(
                    recipientName = "Ariane Resident",
                    initialBody = "Will meet at Ahern Plaza shortly.",
                    isEditing = true,
                    onDismiss = {},
                    onSave = { _, _ -> },
                )
            },
        ),
        // 114. OfflineOutboxUi.kt#OfflineOutboxNotecardDialog
        ConcreteOverlayEntry(
            surfaceId = "offline_outbox_notecard_dialog",
            displayName = "Offline Outbox Notecard Dialog",
            relativeFilePath = "OfflineOutboxUi.kt",
            composableSymbol = "OfflineOutboxNotecardDialog",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                OfflineOutboxNotecardDialog(
                    initialTitle = "Ahern Notes",
                    initialDescription = "Scene notes",
                    initialBody = "Meet by the fountain.",
                    isEditing = true,
                    onDismiss = {},
                    onSave = { _, _, _, _ -> },
                )
            },
        ),
        // 115. OfflineOutboxUi.kt#OfflineOutboxOutfitEditDialog
        ConcreteOverlayEntry(
            surfaceId = "offline_outbox_outfit_edit_dialog",
            displayName = "Offline Outbox Outfit Edit Dialog",
            relativeFilePath = "OfflineOutboxUi.kt",
            composableSymbol = "OfflineOutboxOutfitEditDialog",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                OfflineOutboxOutfitEditDialog(
                    outfitTitle = "Evening Jacket",
                    initialReplace = true,
                    onDismiss = {},
                    onSave = { _, _ -> },
                )
            },
        ),
        // 116. OfflineOutboxUi.kt#OfflineOutboxStudioBuildEditDialog
        ConcreteOverlayEntry(
            surfaceId = "offline_outbox_studio_build_edit_dialog",
            displayName = "Offline Outbox Studio Build Edit Dialog",
            relativeFilePath = "OfflineOutboxUi.kt",
            composableSymbol = "OfflineOutboxStudioBuildEditDialog",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                OfflineOutboxStudioBuildEditDialog(
                    payload = OfflineOutboxPayload.DeferredStudioBuildSync(
                        projectId = "studio-proj-1",
                        projectName = "Ahern Kiosk",
                        pfsFilePath = "/tmp/ahern_kiosk.pfs",
                        targetRegionName = "Ahern",
                    ),
                    onDismiss = {},
                    onSave = { _, _, _, _, _, _ -> },
                )
            },
        ),
        // 117. OfflineOutboxUi.kt#OfflineOutboxReviewSheet
        ConcreteOverlayEntry(
            surfaceId = "offline_outbox_review_sheet",
            displayName = "Offline Outbox Review Sheet",
            relativeFilePath = "OfflineOutboxUi.kt",
            composableSymbol = "OfflineOutboxReviewSheet",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                OfflineOutboxReviewSheet(
                    host = host,
                    items = listOf(
                        OfflineOutboxItem(
                            id = "outbox-1",
                            accountScope = "default",
                            createdAtMs = OverlayFixtureFactory.BASE_EPOCH_MS,
                            updatedAtMs = OverlayFixtureFactory.BASE_EPOCH_MS,
                            payload = OfflineOutboxPayload.QueuedImReply(
                                peerId = OverlayFixtureFactory.PARTNER_ID.toString(),
                                peerDisplayName = "Ariane Resident",
                                messageBody = "See you soon.",
                            ),
                        ),
                    ),
                    syncing = false,
                    syncNotice = null,
                    onDismiss = {},
                )
            },
        ),
        // 118. OutfitColorMatcherUi.kt#ManualColorSwatchPickerDialog
        ConcreteOverlayEntry(
            surfaceId = "manual_color_swatch_picker_dialog",
            displayName = "Manual Color Swatch Picker Dialog",
            relativeFilePath = "OutfitColorMatcherUi.kt",
            composableSymbol = "ManualColorSwatchPickerDialog",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                ManualColorSwatchPickerDialog(
                    selectedColorArgb = 0xFF3366CC.toInt(),
                    onColorSelected = {},
                    onDismiss = {},
                )
            },
        ),
        // 119. OutfitTagsUi.kt#OutfitTagEditorDialog
        ConcreteOverlayEntry(
            surfaceId = "outfit_tag_editor_dialog",
            displayName = "Outfit Tag Editor Dialog",
            relativeFilePath = "OutfitTagsUi.kt",
            composableSymbol = "OutfitTagEditorDialog",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                OutfitTagEditorDialog(
                    outfitName = "Evening Jacket",
                    initialTags = listOf(OutfitTag(facet = OutfitTagFacet.STYLE, value = "formal")),
                    onSave = {},
                    onDismiss = {},
                )
            },
        ),
        // 120. PresenceSettingsDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "presence_settings_dialog",
            displayName = "Presence Settings Dialog",
            relativeFilePath = "PresenceSettingsDialog.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                PresenceSettingsDialog(
                    host = host,
                    onDismiss = {},
                )
            },
        ),
        // 121. ChatLogHistorySheet.kt
        ConcreteOverlayEntry(
            surfaceId = "chat_log_history_sheet",
            displayName = "Chat Log History Sheet",
            relativeFilePath = "ChatLogHistorySheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "chat_log_history_sheet",
            rendersAsDialog = true,
            content = { host ->
                ChatLogHistorySheet(
                    host = host,
                    onDismiss = {},
                )
            },
        ),
        // 122. AltAccountSwitcherDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "alt_account_switcher_dialog",
            displayName = "Alt Account Switcher Dialog",
            relativeFilePath = "AltAccountSwitcherDialog.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                AltAccountSwitcherDialog(
                    host = host,
                    onOpenPresenceSettings = {},
                    onDismiss = {},
                )
            },
        ),
        // 123. RoleplayStudioUi.kt#PersonaStudioSheet
        ConcreteOverlayEntry(
            surfaceId = "persona_studio_sheet",
            displayName = "Persona Studio Sheet",
            relativeFilePath = "RoleplayStudioUi.kt",
            composableSymbol = "PersonaStudioSheet",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rootTag = "persona_studio_sheet",
            rendersAsDialog = true,
            setup = { OverlayFixtureFactory.seedPersonaStudioFixture(it) },
            content = { host ->
                PersonaStudioSheet(
                    host = host,
                    onDismiss = {},
                    onOpenIcLogExport = {},
                )
            },
        ),
        // 124. SocialAndRlvaUi.kt#RlvaAuditSheet
        ConcreteOverlayEntry(
            surfaceId = "rlva_audit_sheet",
            displayName = "RLVa Audit Sheet",
            relativeFilePath = "SocialAndRlvaUi.kt",
            composableSymbol = "RlvaAuditSheet",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "rlva_audit_sheet",
            content = { host ->
                RlvaAuditSheet(
                    host = host,
                    onClose = {},
                )
            },
        ),
        // 125. SocialAndRlvaUi.kt#LovenseControlSheet
        ConcreteOverlayEntry(
            surfaceId = "lovense_control_sheet",
            displayName = "Lovense Control Sheet",
            relativeFilePath = "SocialAndRlvaUi.kt",
            composableSymbol = "LovenseControlSheet",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "lovense_control_sheet",
            content = { host ->
                LovenseControlSheet(
                    host = host,
                    onClose = {},
                )
            },
        ),
        // 126. TryOnSandboxUi.kt#TryOnDiffBottomSheet
        ConcreteOverlayEntry(
            surfaceId = "try_on_diff_bottom_sheet",
            displayName = "Try-On Diff Bottom Sheet",
            relativeFilePath = "TryOnSandboxUi.kt",
            composableSymbol = "TryOnDiffBottomSheet",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                TryOnDiffBottomSheet(
                    state = TryOnSessionState(
                        activeDemoName = "Evening Jacket Demo",
                        triedFolderIds = listOf(OverlayFixtureFactory.OUTFIT_FOLDER_ID),
                        baseline = TryOnOutfitSnapshot(
                            capturedAtMs = OverlayFixtureFactory.BASE_EPOCH_MS,
                            baseOutfitFolderId = OverlayFixtureFactory.OUTFIT_FOLDER_ID,
                            cofTargetIds = emptySet(),
                            wearableOrderDescriptions = emptyMap(),
                            wearablesBySlot = emptyMap(),
                            attachmentsByItemId = emptyMap(),
                            totalArcScore = 18_500,
                        ),
                        diff = TryOnOutfitDiff(
                            attachmentDiffs = emptyList(),
                            wearableDiffs = emptyList(),
                            complexity = TryOnComplexitySummary(
                                baselineArc = 18_500,
                                currentArc = 21_200,
                                deltaArc = 2_700,
                                percentDelta = 15,
                            ),
                        ),
                    ),
                    onDismiss = {},
                    onRevert = {},
                    onKeep = {},
                    onToggleAttachment = {},
                    onToggleWearable = {},
                )
            },
        ),
        // 127. VoiceControlsSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "voice_controls_sheet",
            displayName = "Voice Controls Sheet",
            relativeFilePath = "VoiceControlsSheet.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "voice_controls_sheet",
            content = { host ->
                VoiceControlsSheet(
                    host = host,
                    onClose = {},
                )
            },
        ),
        // --- Embedded *Tab.kt / *Screen.kt modal overlays ---
        // 128. EstatePathfindingTab.kt#PathfindingLinksetEditDialog
        ConcreteOverlayEntry(
            surfaceId = "pathfinding_linkset_edit_dialog",
            displayName = "Pathfinding Linkset Edit Dialog",
            relativeFilePath = "EstatePathfindingTab.kt",
            composableSymbol = "PathfindingLinksetEditDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                PathfindingLinksetEditDialog(
                    linkset = PathfindingLinkset(
                        objectId = OverlayFixtureFactory.OBJECT_ID,
                        name = "Courtyard Walkway",
                        useType = PathfindingLinksetUseType.WALKABLE,
                        walkability = PathfindingWalkability(100, 100, 80, 100),
                        isModifiable = true,
                        landImpact = 4,
                    ),
                    worldInput = host.worldInput,
                    onDismiss = {},
                    onSave = { _, _ -> },
                )
            },
        ),
        // 129. EstatePathfindingTab.kt#PathfindingTerrainWalkabilityDialog
        ConcreteOverlayEntry(
            surfaceId = "pathfinding_terrain_walkability_dialog",
            displayName = "Pathfinding Terrain Walkability Dialog",
            relativeFilePath = "EstatePathfindingTab.kt",
            composableSymbol = "PathfindingTerrainWalkabilityDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                PathfindingTerrainWalkabilityDialog(
                    initial = PathfindingWalkability(100, 100, 100, 100),
                    worldInput = host.worldInput,
                    onDismiss = {},
                    onSave = {},
                )
            },
        ),
        // 130. AreaSearchFilterSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "area_search_filter_sheet",
            displayName = "Area Search Filter Sheet",
            relativeFilePath = "AreaSearchFilterSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "area_search_filter_sheet",
            rendersAsDialog = true,
            content = { host ->
                AreaSearchFilterSheet(
                    host = host,
                    initialDraft = AreaSearchFilterDraft(),
                    includeObjects = true,
                    includeAvatars = true,
                    onlyHoverText = false,
                    onlyLights = false,
                    freezeOrder = false,
                    selectedRange = AreaSearchRange.REGION,
                    onToggleIncludeObjects = {},
                    onToggleIncludeAvatars = {},
                    onToggleOnlyHoverText = {},
                    onToggleOnlyLights = {},
                    onToggleFreezeOrder = {},
                    onSelectRange = {},
                    onApply = {},
                    onReset = {},
                    onDismiss = {},
                )
            },
        ),
        // 131. ClearHistorySheet.kt
        ConcreteOverlayEntry(
            surfaceId = "clear_history_sheet",
            displayName = "Clear History Sheet",
            relativeFilePath = "ClearHistorySheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = CLEAR_HISTORY_SHEET_TAG,
            rendersAsDialog = true,
            content = { host ->
                ClearHistorySheet(
                    host = host,
                    onDismissRequest = {},
                    onCleared = {},
                )
            },
        ),
        // 132. CombatSettingsDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "combat_settings_dialog",
            displayName = "Combat Settings Dialog",
            relativeFilePath = "CombatSettingsDialog.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "combat_settings_dialog",
            rendersAsDialog = true,
            content = { host ->
                CombatSettingsDialog(
                    host = host,
                    isConnected = true,
                    canManageEstate = true,
                    onDismiss = {},
                    onStatus = {},
                )
            },
        ),
        // 133. CombatStatusSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "combat_status_sheet",
            displayName = "Combat Status Sheet",
            relativeFilePath = "CombatStatusSheet.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "combat_status_sheet",
            rendersAsDialog = true,
            shellPolicy = OverlayShellPolicy.WRAPPED_CONTENT_IN_PRODUCTION_SHELL,
            content = { host ->
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                ThemedBottomSheet(
                    onDismissRequest = {},
                    title = "Combat Status",
                    sheetState = sheetState,
                    onClose = {},
                    closeTestTag = "combat_status_close_button",
                    scrollableBody = false,
                    archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
                    modifier = Modifier.testTag("combat_status_sheet_host"),
                ) {
                    CombatStatusSheet(
                        host = host,
                        onClose = {},
                    )
                }
            },
        ),
        // 134. HudToolbarToyboxSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "hud_toolbar_toybox_sheet",
            displayName = "HUD Toolbar Toybox Sheet",
            relativeFilePath = "HudToolbarToyboxSheet.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "hud_toolbar_toybox_sheet",
            rendersAsDialog = true,
            content = { host ->
                HudToolbarToyboxSheet(
                    host = host,
                    initialEdge = HudToolbarDockEdge.BOTTOM,
                    onDismiss = {},
                )
            },
        ),
        // 135. RoutineNfcWriteDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "routine_nfc_write_dialog",
            displayName = "Routine NFC Write Dialog",
            relativeFilePath = "RoutineNfcWriteDialog.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { _ ->
                RoutineNfcWriteDialog(
                    routine = QuickRoutine(
                        id = "photo-session",
                        name = "Photo Session",
                        summary = "Switch to photo lighting and hide HUDs.",
                        icon = QuickRoutineIcon.PHOTO_CAMERA,
                        steps = listOf(
                            QuickRoutineStep(
                                label = "Set midday lighting",
                                toolName = "set_environment_preset",
                            ),
                        ),
                    ),
                    statusMessage = null,
                    statusIsError = false,
                    onWriteFeedback = { _, _, _ -> },
                    onDismiss = {},
                )
            },
        ),
        // 136. ContactSheetStudioSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "contact_sheet_studio_sheet",
            displayName = "Contact Sheet Studio Sheet",
            relativeFilePath = "ContactSheetStudioSheet.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rootTag = "contact_sheet_studio",
            rendersAsDialog = true,
            content = { host ->
                ContactSheetStudioSheet(
                    host = host,
                    tiles = emptyList(),
                    preset = TurnaroundPreset.LOOKBOOK_4,
                    studioBackdrop = StudioBackdropMode.STUDIO_BLACK,
                    onDismiss = {},
                )
            },
        ),
        // 137. GridSearchDetailDialogs.kt#GridSearchPlaceDetailDialog
        ConcreteOverlayEntry(
            surfaceId = "grid_search_detail_dialogs",
            displayName = "Grid Search Place Detail Dialog",
            relativeFilePath = "GridSearchDetailDialogs.kt",
            composableSymbol = "GridSearchPlaceDetailDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "grid_search_place_dialog",
            rendersAsDialog = true,
            content = { _ ->
                GridSearchPlaceDetailDialog(
                    info = ParcelDirectoryInfo(
                        parcelId = OverlayFixtureFactory.PARCEL_ID,
                        ownerId = OverlayFixtureFactory.PARTNER_ID,
                        name = "Ahern Welcome Plaza",
                        description = "Public sandbox plaza and PBR lighting showcase.",
                        actualArea = 4096,
                        billableArea = 4096,
                        flags = 0,
                        globalX = 256128f,
                        globalY = 256128f,
                        globalZ = 24f,
                        simName = "Ahern",
                        snapshotId = UUID(0L, 0L),
                        dwell = 1420f,
                        salePrice = 0,
                        auctionId = 0,
                    ),
                    parcelFallbackLabel = "Parcel",
                    isConnected = true,
                    onOpenOwnerProfile = {},
                    onShowOnMap = {},
                    onTeleport = {},
                    onDismiss = {},
                )
            },
        ),
        // 138. OfflineColladaExportDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "offline_collada_export_dialog",
            displayName = "Offline COLLADA Export Dialog",
            relativeFilePath = "OfflineColladaExportDialog.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rootTag = "offline_build_collada_dialog",
            rendersAsDialog = true,
            content = { _ ->
                OfflineColladaExportDialog(
                    allPrims = emptyList(),
                    selectedLocalIds = emptyList(),
                    isExporting = false,
                    meshBytesProvider = { null },
                    sculptBytesProvider = { null },
                    decodedMeshProvider = { _, _ -> null },
                    decodedSculptProvider = { null },
                    baseMaterialProvider = { null },
                    materialOverridesProvider = { null },
                    localTextureExists = { false },
                    maxMeshInflatedBytes = 1_048_576,
                    maxSculptSourcePixels = 65_536L,
                    onDismiss = {},
                    onConfirmExport = { _, _, _ -> },
                )
            },
        ),
        // 139. ParcelVenueProfileSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "parcel_venue_profile_sheet",
            displayName = "Parcel Venue Profile Sheet",
            relativeFilePath = "ParcelVenueProfileSheet.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "venue_profile_sheet",
            content = { host ->
                HingeSafeModalFrame(
                    paneContentAlignment = Alignment.BottomCenter,
                    fillWindowWhenUnconstrained = false,
                    paneTestTag = "hinge_safe_parcel_venue_profile_pane",
                ) {
                    ParcelVenueProfileSheet(
                        host = host,
                        onClose = {},
                    )
                }
            },
        ),
        // 140. ShoppingWishlistDrawer.kt
        ConcreteOverlayEntry(
            surfaceId = "shopping_wishlist_drawer",
            displayName = "Shopping Wishlist Drawer",
            relativeFilePath = "ShoppingWishlistDrawer.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "shopping_wishlist_drawer",
            rendersAsDialog = true,
            setup = { app ->
                OverlayFixtureFactory.seedBaseHost(app)
                app.host.openShoppingWishlist()
            },
            content = { host ->
                ShoppingWishlistDrawerHost(host = host)
            },
        ),
        // 141. WorldObjectDetailsDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "world_object_details_dialog",
            displayName = "World Object Details Dialog",
            relativeFilePath = "WorldObjectDetailsDialog.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rendersAsDialog = true,
            content = { host ->
                ObjectDetailsDialog(
                    host = host,
                    hit = OverlayFixtureFactory.samplePickHit(),
                    onDismiss = {},
                )
            },
        ),
        // 142. components/UnifiedSoundSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "unified_sound_sheet",
            displayName = "Unified Sound Sheet",
            relativeFilePath = "components/UnifiedSoundSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "topbar_sound_sheet",
            rendersAsDialog = true,
            content = { host ->
                UnifiedSoundSheetDialog(
                    host = host,
                    onDismiss = {},
                )
            },
        ),
        // 143. GriefGuardOverlays.kt#VisualComfortShieldSheet
        ConcreteOverlayEntry(
            surfaceId = "visual_comfort_shield_sheet",
            displayName = "Visual Comfort Shield Sheet",
            relativeFilePath = "GriefGuardOverlays.kt",
            composableSymbol = "VisualComfortShieldSheet",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "visual_comfort_shield_sheet",
            content = { _ ->
                HingeSafeModalFrame(
                    paneContentAlignment = Alignment.BottomCenter,
                    fillWindowWhenUnconstrained = false,
                    paneTestTag = "hinge_safe_visual_comfort_pane",
                ) {
                    VisualComfortShieldSheet(
                        settings = VisualComfortSettings(),
                        panicShieldActive = false,
                        activeQuarantineCount = 0,
                        onSelectMode = {},
                        onToggleStrobeRateCap = {},
                        onToggleGlareCeiling = {},
                        onToggleSmoothSkyLightning = {},
                        onToggleAutoQuarantineStrobes = {},
                        onOpenQuarantineTray = {},
                        onTogglePanicShield = {},
                        onClose = {},
                    )
                }
            },
        ),
        // 144. GriefGuardOverlays.kt#GriefGuardQuarantineTraySheet
        ConcreteOverlayEntry(
            surfaceId = "grief_guard_quarantine_tray_sheet",
            displayName = "Grief Guard Quarantine Tray Sheet",
            relativeFilePath = "GriefGuardOverlays.kt",
            composableSymbol = "GriefGuardQuarantineTraySheet",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            content = { _ ->
                HingeSafeModalFrame(
                    paneContentAlignment = Alignment.BottomCenter,
                    fillWindowWhenUnconstrained = false,
                    paneTestTag = "hinge_safe_grief_guard_tray_pane",
                ) {
                    GriefGuardQuarantineTraySheet(
                        panicShield = GriefPanicShieldState(),
                        griefGuardState = GriefGuardState(),
                        onSetPanicShieldActive = {},
                        onRestoreIncident = {},
                        onPromotePermanent = {},
                        onReportAbuse = {},
                    )
                }
            },
        ),
        // 145. GestureStepEditorDialogs.kt#GestureStepEditorDialog
        ConcreteOverlayEntry(
            surfaceId = "gesture_step_editor_dialogs",
            displayName = "Gesture Step Editor Dialog",
            relativeFilePath = "GestureStepEditorDialogs.kt",
            composableSymbol = "GestureStepEditorDialog",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "gesture_step_chat_dialog",
            rendersAsDialog = true,
            content = { _ ->
                GestureStepEditorDialog(
                    request = GestureStepEditorRequest(kind = GestureStepKind.CHAT),
                    inventoryItems = emptyList(),
                    animationItems = emptyList(),
                    soundItems = emptyList(),
                    isCrawling = false,
                    animationPickerLoadState = AssetPickerLoadState(),
                    soundPickerLoadState = AssetPickerLoadState(),
                    onReloadAnimations = null,
                    onReloadSounds = null,
                    textFieldModifier = { Modifier },
                    onConfirm = {},
                    onDismiss = {},
                )
            },
        ),
        // 146. SoundParcelVideoDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "sound_parcel_video_dialog",
            displayName = "Parcel Video Player Dialog",
            relativeFilePath = "SoundParcelVideoDialog.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "parcel_video_dialog",
            rendersAsDialog = true,
            content = { host ->
                ParcelVideoPlayerDialog(
                    host = host,
                    url = "https://example.invalid/parcel-stream.mp4",
                    volume = 0.75f,
                    onDismiss = {},
                )
            },
        ),
        // 147. Hud2dSnapGridOverlay.kt
        ConcreteOverlayEntry(
            surfaceId = "hud_2d_snap_grid_overlay",
            displayName = "HUD 2D Snap Grid Overlay",
            relativeFilePath = "Hud2dSnapGridOverlay.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "hud_2d_snap_grid_overlay",
            content = { _ ->
                Box(modifier = Modifier.fillMaxSize()) {
                    Hud2dSnapGridOverlay(
                        layoutSettings = HudOverlayLayoutSettings(),
                        activeDragGuide = null,
                        modifier = Modifier.fillMaxSize(),
                    )
                    HingeSafeOverlayFrame(
                        verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                        paneContentAlignment = Alignment.TopCenter,
                        paneTestTag = "hud_2d_edit_banner_hinge_pane",
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Hud2dLayoutEditBanner(
                            hasCustomPositions = true,
                            onResetLayout = {},
                            onDone = {},
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            },
        ),
        // 148. HudMacroStripOverlay.kt
        ConcreteOverlayEntry(
            surfaceId = "hud_macro_strip_overlay",
            displayName = "HUD Macro Strip Overlay",
            relativeFilePath = "HudMacroStripOverlay.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "hud_macro_strip_overlay",
            content = { _ ->
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                    paneContentAlignment = Alignment.BottomCenter,
                    paneTestTag = "world_macro_strip_hinge_pane",
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(
                        modifier = Modifier.padding(12.dp),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        HudMacroStripOverlay(
                            macros = listOf(
                                HudTapMacro(
                                    id = "macro_ao_stand",
                                    label = "Stand",
                                    hudKey = HudStableKey.ObjectUuid(UUID.fromString("00000000-0000-0000-0000-000000000901")),
                                    hudLabel = "Vista AO",
                                ),
                                HudTapMacro(
                                    id = "macro_dance",
                                    label = "Dance",
                                    hudKey = HudStableKey.ObjectUuid(UUID.fromString("00000000-0000-0000-0000-000000000902")),
                                    hudLabel = "Dance HUD",
                                ),
                            ),
                            canShowHuds = true,
                            recordModeEnabled = false,
                            onTriggerMacro = {},
                            onToggleRecordMode = {},
                            onCollapse = {},
                        )
                    }
                }
            },
        ),
        // 149. HudPrecisionLoupeOverlay.kt
        ConcreteOverlayEntry(
            surfaceId = "hud_precision_loupe_overlay",
            displayName = "HUD Precision Loupe Overlay",
            relativeFilePath = "HudPrecisionLoupeOverlay.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "hud_precision_loupe_overlay",
            content = { _ ->
                val sampleBitmap = remember {
                    Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
                }
                HudPrecisionLoupeOverlay(
                    snapshotBitmap = sampleBitmap,
                    reticleX = 0.5f,
                    reticleY = 0.5f,
                    pinOnRelease = false,
                    onTogglePinOnRelease = {},
                    modifier = Modifier.fillMaxSize(),
                )
            },
        ),
        // 150. LoginStartupOverlay.kt
        ConcreteOverlayEntry(
            surfaceId = "login_startup_overlay",
            displayName = "Login Startup Overlay",
            relativeFilePath = "LoginStartupOverlay.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "login_startup_overlay",
            content = { host ->
                LoginStartupOverlay(
                    host = host,
                    startupOverlay = StartupOverlay.OFFLINE_HUB,
                    gridKey = "secondlife",
                    name = "Test Resident",
                    onBack = {},
                    onNavigateOverlay = {},
                    onOpenDiagnosticsFromDev = {},
                    onOpenMcpFromDev = {},
                    onConnectAndTeleport = { _, _ -> },
                )
            },
        ),
        // 151. LookCompareOverlay.kt
        ConcreteOverlayEntry(
            surfaceId = "look_compare_overlay",
            displayName = "Look Compare Overlay",
            relativeFilePath = "LookCompareOverlay.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "look_compare_overlay",
            content = { _ ->
                Box(modifier = Modifier.fillMaxSize()) {
                    ViewportLookCompareOverlay(
                        visible = true,
                        splitRatio = 0.5f,
                        beforeLabel = "Original",
                        onSplitRatioChange = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                    HingeSafeOverlayFrame(
                        verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                        paneContentAlignment = Alignment.BottomCenter,
                        paneTestTag = "phototools_look_compare_bar_hinge_pane",
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        PhototoolsLookCompareBar(
                            comparison = CinematicLookComparisonState(splitWipeEnabled = true),
                            compareEnabled = true,
                            liveSplitAvailability = LiveSplitWipeAvailability(available = true),
                            onBypassChange = {},
                            onSplitWipeToggle = {},
                            onTogglePinReference = {},
                            onResetLook = {},
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            },
        ),
        // 152. SoundRadarOverlay.kt
        ConcreteOverlayEntry(
            surfaceId = "sound_radar_overlay",
            displayName = "Sound Radar Overlay",
            relativeFilePath = "SoundRadarOverlay.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "sound_radar_overlay",
            content = { _ ->
                val blipsFlow = remember {
                    MutableStateFlow(
                        listOf(
                            SoundRadarBlip(
                                id = "blip_voice_1",
                                kind = SoundRadarBlipKind.VOICE,
                                azimuthRad = 1.6f,
                                elevationRad = 0f,
                                distanceMeters = 8.5f,
                                intensity = 0.85f,
                                label = "Maren Resident",
                                sourceId = OverlayFixtureFactory.PARTNER_ID,
                                captionText = "Meet by the Ahern plaza fountain",
                                captionTimestampMs = OverlayFixtureFactory.BASE_EPOCH_MS,
                                captionIsLive = true,
                            ),
                            SoundRadarBlip(
                                id = "blip_obj_1",
                                kind = SoundRadarBlipKind.OBJECT_SOUND,
                                azimuthRad = -1.2f,
                                elevationRad = 0.1f,
                                distanceMeters = 14.0f,
                                intensity = 0.55f,
                                label = "Plaza Fountain",
                            ),
                        ),
                    )
                }
                SoundRadarOverlay(
                    blipsFlow = blipsFlow,
                    visible = true,
                    hudTopClearance = 56.dp,
                    hudBottomClearance = 72.dp,
                    showEdgeVoiceCaptionPills = true,
                    modifier = Modifier.fillMaxSize(),
                )
            },
        ),
        // 153. WorldCameraPassthroughOverlay.kt
        ConcreteOverlayEntry(
            surfaceId = "world_camera_passthrough_overlay",
            displayName = "World Camera Passthrough Overlay",
            relativeFilePath = "WorldCameraPassthroughOverlay.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "world_camera_passthrough_overlay",
            content = { _ ->
                WorldCameraPassthroughOverlay(
                    state = CameraPassthroughState(requested = true, active = true),
                    notice = null,
                    captureMode = PhototoolsCaptureMode.PHOTO,
                    videoRecordingSupported = true,
                    isVideoRecording = false,
                    isCapturingPhoto = false,
                    onExitPassthrough = {},
                    onResetAnchor = {},
                    onRecenter = {},
                    onToggleLiveLightMatch = {},
                    onToggleLens = {},
                    onOpenPhototools = {},
                    onSelectCaptureMode = {},
                    onShutterClick = {},
                    modifier = Modifier.fillMaxSize(),
                )
            },
        ),
        // 154. WorldInlineSubViewOverlay.kt
        ConcreteOverlayEntry(
            surfaceId = "world_inline_sub_view_overlay",
            displayName = "World Inline Sub-View Overlay",
            relativeFilePath = "WorldInlineSubViewOverlay.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "world_inline_sub_view_overlay",
            content = { _ ->
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                    paneContentAlignment = Alignment.TopCenter,
                    paneTestTag = "world_inline_subview_hinge_pane",
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(
                        modifier = Modifier.padding(12.dp),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        WorldInlineSubViewOverlay(
                            worldSubView = "camera",
                            camMode = CameraMode.ORBIT,
                            drawDistanceMeters = 128f,
                            qualityPreset = GraphicsPreset.MID,
                            frameRateCap = FrameRateCap.FPS_60,
                            shadowDetail = 2,
                            batterySaverEnabled = false,
                            onSelectSubView = {},
                            onSnapFront = {},
                            onSelectOrbit = {},
                            onSelectMouselook = {},
                            onCycleDrawDistance = {},
                            onCycleQuality = {},
                            onCycleFrameRateCap = {},
                            onCycleShadowDetail = {},
                            onToggleBatterySaver = {},
                        )
                    }
                }
            },
        ),
        // 155. WorldLagMeterOverlay.kt
        ConcreteOverlayEntry(
            surfaceId = "world_lag_meter_overlay",
            displayName = "World Lag Meter Overlay",
            relativeFilePath = "WorldLagMeterOverlay.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "world_lag_meter_overlay",
            content = { _ ->
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                    paneContentAlignment = Alignment.TopEnd,
                    paneTestTag = "world_lag_meter_hinge_pane",
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(
                        modifier = Modifier.padding(12.dp),
                        contentAlignment = Alignment.TopEnd,
                    ) {
                        WorldLagMeterOverlay(
                            worldStats = WorldStats(fps = 58, drawn = 142, objectsInRegion = 320, vramUsedMb = 180),
                            simTelemetry = SimTelemetry(
                                simFps = 44.8f,
                                timeDilation = 0.99f,
                                physicsFps = 45.0f,
                                pingRttMs = 42L,
                                packetLossRatio = 0.002f,
                                updatedAtMs = OverlayFixtureFactory.BASE_EPOCH_MS,
                            ),
                            regionName = "Ahern",
                            vramBudgetMb = 512,
                            onDisableOverlay = {},
                            initialExpanded = true,
                            nowMsOverride = OverlayFixtureFactory.BASE_EPOCH_MS + 1_000L,
                        )
                    }
                }
            },
        ),
        // 156. WorldMinimapOverlay.kt
        ConcreteOverlayEntry(
            surfaceId = "world_minimap_overlay",
            displayName = "World Minimap Overlay",
            relativeFilePath = "WorldMinimapOverlay.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "world_minimap_overlay",
            content = { _ ->
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp),
                    contentAlignment = Alignment.TopEnd,
                ) {
                    val isCompactHeight = maxHeight < 480.dp
                    WorldMinimapOverlay(
                        state = MiniMapState(visible = true),
                        selfPos = Vec3(128f, 128f, 24f),
                        selfId = UUID.fromString("00000000-0000-0000-0000-000000000101"),
                        cameraYawRad = 0f,
                        nearbyAvatars = emptyList(),
                        rlvaCanShowMinimap = true,
                        rlvaCanShowLocation = true,
                        compact = isCompactHeight,
                        showHintLine = !isCompactHeight,
                        onTapWalk = { _, _ -> },
                        onLongPressTeleport = { _, _ -> },
                        onCycleZoom = {},
                        onToggleRotate = {},
                        onClose = {},
                    )
                }
            },
        ),
        // 157. WorldPerformanceOverlay.kt
        ConcreteOverlayEntry(
            surfaceId = "world_performance_overlay",
            displayName = "World Performance Overlay",
            relativeFilePath = "WorldPerformanceOverlay.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "world_performance_overlay",
            content = { _ ->
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                    paneContentAlignment = Alignment.TopEnd,
                    paneTestTag = "world_performance_hinge_pane",
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(
                        modifier = Modifier.padding(12.dp),
                        contentAlignment = Alignment.TopEnd,
                    ) {
                        WorldPerformanceMonitorOverlay(
                            stats = WorldStats(fps = 60, drawn = 180, objectsInRegion = 420, vramUsedMb = 210),
                            vramBudgetMb = 512,
                            preloadTelemetry = PredictivePreloadTelemetry(),
                            diagnosticHudEnabled = true,
                            onDisableOverlay = {},
                        )
                    }
                }
            },
        ),
        // 158. WorldStatsOverlay.kt
        ConcreteOverlayEntry(
            surfaceId = "world_stats_overlay",
            displayName = "World Stats Overlay",
            relativeFilePath = "WorldStatsOverlay.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "world_stats_overlay",
            content = { _ ->
                val statsFlow = remember {
                    MutableStateFlow(WorldStats(fps = 59, drawn = 160, objectsInRegion = 380, vramUsedMb = 195))
                }
                val preloadFlow = remember { MutableStateFlow(PredictivePreloadTelemetry()) }
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                    paneContentAlignment = Alignment.TopEnd,
                    paneTestTag = "world_stats_hinge_pane",
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(
                        modifier = Modifier.padding(12.dp),
                        contentAlignment = Alignment.TopEnd,
                    ) {
                        WorldStatsAndPerformanceOverlay(
                            perfMonitorEnabled = true,
                            showRenderStats = true,
                            latestWorldStatsFlow = statsFlow,
                            preloadTelemetryFlow = preloadFlow,
                            vramBudgetMb = 512,
                            developerMode = true,
                            onDisablePerfMonitor = {},
                            regionName = "Ahern",
                        )
                    }
                }
            },
        ),
        // 159. lens/VisualLensCropOverlay.kt
        ConcreteOverlayEntry(
            surfaceId = "visual_lens_crop_overlay",
            displayName = "Visual Lens Crop Overlay",
            relativeFilePath = "lens/VisualLensCropOverlay.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "visual_lens_crop_overlay",
            content = { _ ->
                val sampleImage: ImageBitmap = remember {
                    Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).asImageBitmap()
                }
                VisualLensCropOverlay(
                    snapshotImage = sampleImage,
                    cropRect = NormalizedCropRect(0.2f, 0.2f, 0.8f, 0.8f),
                    onCropChange = {},
                    onConfirmScan = {},
                    onRecapture = {},
                    onCancel = {},
                    modifier = Modifier.fillMaxSize(),
                )
            },
        ),
        // 160. PlacesDrawerModalOverlay.kt
        ConcreteOverlayEntry(
            surfaceId = "places_drawer_modal_overlay",
            displayName = "Places Drawer Modal Overlay",
            relativeFilePath = "PlacesDrawerModalOverlay.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "places_drawer_overlay",
            content = { _ ->
                PlacesDrawerModalOverlay(
                    placesTitle = "Places",
                    isFullWidth = false,
                    onDismiss = {},
                ) { _ ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Places",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "Ahern Plaza — 128, 128, 24",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            },
        ),
        // 161. WorldHudTopOverlay.kt
        ConcreteOverlayEntry(
            surfaceId = "world_hud_top_overlay",
            displayName = "World HUD Top Overlay",
            relativeFilePath = "WorldHudTopOverlay.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "world_screen_hud_root",
            content = { host ->
                val selection = remember(host) { FakeWorldRenderEngine() to RenderBackendStatus() }
                WorldScreenHudTestHost(
                    host = host,
                    selection = selection,
                )
            },
        ),
        // 162. WorldHudBottomControlsOverlay.kt
        ConcreteOverlayEntry(
            surfaceId = "world_hud_bottom_controls_overlay",
            displayName = "World HUD Bottom Controls Overlay",
            relativeFilePath = "WorldHudBottomControlsOverlay.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "world_screen_hud_root",
            setup = { app ->
                OverlayFixtureFactory.seedBaseHost(app)
                app.host.setHudTopEssentialsBarVisible(false)
            },
            content = { host ->
                val selection = remember(host) { FakeWorldRenderEngine() to RenderBackendStatus() }
                WorldScreenHudTestHost(
                    host = host,
                    selection = selection,
                )
            },
        ),
        // 163. WorldMovementPadOverlay.kt
        ConcreteOverlayEntry(
            surfaceId = "world_movement_pad_overlay",
            displayName = "World Movement Pad Overlay",
            relativeFilePath = "WorldMovementPadOverlay.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "world_movement_pad_overlay",
            content = { host ->
                val fwdInteraction = remember { MutableInteractionSource() }
                val leftInteraction = remember { MutableInteractionSource() }
                val rightInteraction = remember { MutableInteractionSource() }
                val backInteraction = remember { MutableInteractionSource() }
                Box(modifier = Modifier.fillMaxSize()) {
                    Hud2dClusterPlaceholder(
                        clusterId = Hud2dClusterId.MOVEMENT_PAD,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(16.dp),
                    )
                    WorldMovementPadOverlay(
                        host = host,
                        isConnected = true,
                        bottomSlots = WorldHudBottomSlots(
                            movementPadAlignment = Alignment.BottomStart,
                            movementPadHorizontalAlignment = Alignment.Start,
                            camFlyAlignment = Alignment.BottomEnd,
                            camFlyHorizontalAlignment = Alignment.End,
                            autoHideWhenIdle = false,
                        ),
                        extraHudPadH = 8.dp,
                        trailingDrawerClearance = 0.dp,
                        hudBottomClearance = 16.dp,
                        hudEditLayoutMode = true,
                        hud2dEditLayoutMode = true,
                        hardwareInputEnabled = false,
                        chatMiniFeedExpanded = false,
                        movementPadRevealed = true,
                        onMovementPadRevealedChange = {},
                        movementControlStyle = MovementControlStyle.DPAD,
                        camMode = CameraMode.ORBIT,
                        alwaysRun = false,
                        rlvaCanAlwaysRun = true,
                        hapticsEnabled = false,
                        joystickHorizontalMode = JoystickHorizontalMode.TURN,
                        isNarrowActionStack = false,
                        joystickDiameter = 112.dp,
                        dpadButtonSize = 48.dp,
                        movementButtonSize = 48.dp,
                        movementSpacing = 6.dp,
                        onTouchJoystickStateChange = {},
                        onPulseForwardStep = {},
                        onPulseTurnStep = {},
                        onPulseStrafeStep = {},
                        fwdInteraction = fwdInteraction,
                        leftInteraction = leftInteraction,
                        rightInteraction = rightInteraction,
                        backInteraction = backInteraction,
                        onSizeChanged = { _, _ -> },
                    )
                }
            },
        ),
        // 164. GriefGuardOverlays.kt#GriefGuardHudBanner
        ConcreteOverlayEntry(
            surfaceId = "grief_guard_hud_banner",
            displayName = "Grief Guard HUD Banner",
            relativeFilePath = "GriefGuardOverlays.kt",
            composableSymbol = "GriefGuardHudBanner",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "world_grief_guard_banner",
            content = { _ ->
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                    paneContentAlignment = Alignment.TopCenter,
                    paneTestTag = "grief_guard_banner_hinge_pane",
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(
                        modifier = Modifier.padding(12.dp),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        GriefGuardHudBanner(
                            panicShield = GriefPanicShieldState(active = true),
                            griefGuardState = GriefGuardState(),
                            onOpenQuarantineTray = {},
                            onTurnOffPanicShield = {},
                            onUndoIncident = {},
                            onDismissBanner = {},
                        )
                    }
                }
            },
        ),
        // 165. McpHudOverlays.kt#McpHudKillSwitchChip
        ConcreteOverlayEntry(
            surfaceId = "mcp_hud_kill_switch_chip",
            displayName = "MCP HUD Kill Switch Chip",
            relativeFilePath = "McpHudOverlays.kt",
            composableSymbol = "McpHudKillSwitchChip",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "mcp_hud_kill_switch_chip",
            content = { _ ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp),
                    contentAlignment = Alignment.TopEnd,
                ) {
                    McpHudKillSwitchChip(
                        killSwitchEngaged = false,
                        pendingCount = 2,
                        onKillSwitch = {},
                        onOpenCenter = {},
                    )
                }
            },
        ),
        // 166. McpHudOverlays.kt#McpApprovalOverlayCard
        ConcreteOverlayEntry(
            surfaceId = "mcp_approval_overlay_card",
            displayName = "MCP Approval Overlay Card",
            relativeFilePath = "McpHudOverlays.kt",
            composableSymbol = "McpApprovalOverlayCard",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "mcp_approval_card",
            content = { _ ->
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                    paneContentAlignment = Alignment.TopCenter,
                    paneTestTag = "mcp_approval_overlay_pane",
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(
                        modifier = Modifier.padding(12.dp),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        McpApprovalOverlayCard(
                            pending = McpPendingApproval(
                                id = "mcp_req_001",
                                clientName = "Claude Desktop",
                                toolName = "teleport_to_region",
                                toolTitle = "Teleport to Ahern",
                                category = McpToolCategory.entries.first(),
                                argumentsSummary = "region=Ahern, x=128, y=128, z=24",
                                createdAtMs = OverlayFixtureFactory.BASE_EPOCH_MS,
                                expiresAtMs = OverlayFixtureFactory.BASE_EPOCH_MS + 60_000L,
                                canApproveForSession = true,
                            ),
                            queueCount = 1,
                            onDecision = { _, _ -> },
                            onKillSwitch = {},
                            onExtend = {},
                        )
                    }
                }
            },
        ),
        // 167. WorldTheaterAndSnapshotOverlays.kt
        ConcreteOverlayEntry(
            surfaceId = "world_theater_and_snapshot_overlays",
            displayName = "World Theater and Snapshot Overlays",
            relativeFilePath = "WorldTheaterAndSnapshotOverlays.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "world_screen_hud_root",
            setup = { app ->
                OverlayFixtureFactory.seedBaseHost(app)
                app.host.setHudBottomChatBarVisible(false)
                app.host.setHudActionClusterVisible(false)
            },
            content = { host ->
                val selection = remember(host) { FakeWorldRenderEngine() to RenderBackendStatus() }
                WorldScreenHudTestHost(
                    host = host,
                    selection = selection,
                    zenMode = false,
                )
            },
        ),
        // 168. GridSearchInspectorSheets.kt
        ConcreteOverlayEntry(
            surfaceId = "grid_search_inspector_sheets",
            displayName = "Grid Search Region Inspector Dialog",
            relativeFilePath = "GridSearchInspectorSheets.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "grid_search_region_dialog",
            rendersAsDialog = true,
            content = { host ->
                val context = LocalContext.current
                val scope = rememberCoroutineScope()
                val queryState = remember { mutableStateOf("") }
                val filtersExpandedState = remember { mutableStateOf(false) }
                val includeGeneralState = remember { mutableStateOf(true) }
                val includeModerateState = remember { mutableStateOf(true) }
                val includeAdultState = remember { mutableStateOf(false) }
                val placeCategoryState = remember { mutableIntStateOf(0) }
                val eventCategoryState = remember { mutableIntStateOf(0) }
                val eventDateModeState = remember { mutableStateOf(GridSearchEventDateMode.UPCOMING) }
                val eventDayOffsetState = remember { mutableIntStateOf(0) }
                val classifiedCategoryState = remember { mutableIntStateOf(0) }
                val landTypeState = remember { mutableStateOf(GridSearchLandType.ALL) }
                val maxPriceTextState = remember { mutableStateOf("") }
                val minAreaTextState = remember { mutableStateOf("") }
                val sortOrderState = remember { mutableStateOf(GridSearchSortOrder.DEFAULT) }
                val regionFilterState = remember { mutableStateOf("Ahern") }
                val regionDraftState = remember { mutableStateOf("Ahern") }
                val state = remember(host, context, scope) {
                    GridSearchScreenState(
                        host = host,
                        ctx = context,
                        scope = scope,
                        queryState = queryState,
                        filtersExpandedState = filtersExpandedState,
                        includeGeneralState = includeGeneralState,
                        includeModerateState = includeModerateState,
                        includeAdultState = includeAdultState,
                        placeCategoryState = placeCategoryState,
                        eventCategoryState = eventCategoryState,
                        eventDateModeState = eventDateModeState,
                        eventDayOffsetState = eventDayOffsetState,
                        classifiedCategoryState = classifiedCategoryState,
                        landTypeState = landTypeState,
                        maxPriceTextState = maxPriceTextState,
                        minAreaTextState = minAreaTextState,
                        sortOrderState = sortOrderState,
                        regionFilterState = regionFilterState,
                        regionDraftState = regionDraftState,
                        initialTab = GridSearchTab.PLACES,
                    ).apply {
                        regionDialogOpen = true
                    }
                }
                state.RegionAndPlaceInspectorSheets(
                    isConnected = true,
                    searchState = GridSearchState(),
                    parcelFallbackLabel = "Parcel",
                    teleportLabel = "Teleport",
                )
            },
        ),
        // 171. InventoryLinkManagerPickerSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "inventory_link_manager_picker_sheet",
            displayName = "Inventory Link Manager Picker Sheet",
            relativeFilePath = "InventoryLinkManagerPickerSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "link_manager_item_picker_sheet",
            rendersAsDialog = true,
            content = { _ ->
                val folder = InventoryFolder(
                    id = OverlayFixtureFactory.OUTFIT_FOLDER_ID,
                    parentId = OverlayFixtureFactory.ROOT_FOLDER_ID,
                    name = "Outfits",
                    typeDefault = -1,
                    version = 1,
                )
                val inv = InventoryState(
                    rootId = OverlayFixtureFactory.ROOT_FOLDER_ID,
                    folders = mapOf(folder.id to folder),
                    items = mapOf(
                        folder.id to listOf(
                            InventoryItem(
                                id = OverlayFixtureFactory.NOTECARD_ITEM_ID,
                                parentId = folder.id,
                                name = "Outfit Style Guide",
                                assetType = 7,
                                invType = 7,
                                assetId = OverlayFixtureFactory.NOTECARD_ITEM_ID,
                                description = "Style notes",
                                ownerMask = InventoryPermissions.PERM_ALL,
                                nextOwnerMask = InventoryPermissions.PERM_COPY,
                            ),
                            InventoryItem(
                                id = OverlayFixtureFactory.LANDMARK_ITEM_ID,
                                parentId = folder.id,
                                name = "Home Studio Landmark",
                                assetType = 3,
                                invType = 3,
                                assetId = OverlayFixtureFactory.LANDMARK_ITEM_ID,
                                description = "Studio landmark",
                                ownerMask = InventoryPermissions.PERM_ALL,
                                nextOwnerMask = InventoryPermissions.PERM_COPY,
                            ),
                        ),
                    ),
                    loaded = setOf(OverlayFixtureFactory.ROOT_FOLDER_ID, folder.id),
                )
                LinkManagerItemPickerSheet(
                    inv = inv,
                    title = "Pick Source Item",
                    allowLinks = false,
                    excludeItemId = null,
                    scanDispatcher = Dispatchers.Unconfined,
                    onSelect = {},
                    onDismiss = {},
                )
            },
        ),
        // 174. SystemDialogScriptSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "system_dialog_script_sheet",
            displayName = "System Dialog Script Sheet",
            relativeFilePath = "SystemDialogScriptSheet.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "script_dialog_card",
            rendersAsDialog = true,
            shellPolicy = OverlayShellPolicy.WRAPPED_CONTENT_IN_PRODUCTION_SHELL,
            content = { host ->
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                ThemedBottomSheet(
                    onDismissRequest = {},
                    paneTitleText = "Script Dialog",
                    sheetState = sheetState,
                ) {
                    ScriptDialogSheetContent(
                        host = host,
                        dialog = ScriptDialog(
                            objectId = OverlayFixtureFactory.OBJECT_ID,
                            objectName = "Ahern Teleporter",
                            ownerName = "Ariane Resident",
                            message = "Select a destination floor:",
                            channel = -42,
                            imageId = UUID(0, 0),
                            buttons = listOf("Lobby", "Sky Deck", "Gallery"),
                            ownerId = OverlayFixtureFactory.PARTNER_ID,
                            receivedAt = OverlayFixtureFactory.BASE_EPOCH_MS,
                        ),
                        queueSize = 1,
                        isConnected = true,
                        disconnectedMsg = "Disconnected",
                        reconnectingNotice = null,
                        onDisconnected = {},
                    )
                }
            },
        ),
        // 175. components/BedtimeWindDownSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "bedtime_wind_down_sheet",
            displayName = "Bedtime Wind-Down Sheet",
            relativeFilePath = "components/BedtimeWindDownSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "bedtime_wind_down_sheet",
            rendersAsDialog = true,
            content = { _ ->
                BedtimeWindDownSheet(
                    sleepTimerState = SleepTimerState(
                        isActive = true,
                        remainingMs = 30 * 60_000L,
                        totalDurationMs = 30 * 60_000L,
                        fadeDurationMs = 30_000L,
                    ),
                    audioSettings = AudioSettings(musicOn = true, musicVolume = 0.7f),
                    onStartPreset = {},
                    onFadeSecondsChange = {},
                    onPostFadeActionChange = {},
                    onExtend15m = {},
                    onCancelTimer = {},
                    onDismiss = {},
                )
            },
        ),
        // 176. GroupNotificationRulesSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "group_notification_rules_sheet",
            displayName = "Group Notification Rules Sheet",
            relativeFilePath = "GroupNotificationRulesSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "group_notif_rules_sheet",
            rendersAsDialog = true,
            content = { _ ->
                GroupNotificationRulesSheet(
                    groupName = "Linkpoint Builders",
                    initialRule = GroupNotificationRule(),
                    activeSilenceRule = null,
                    onSaveRule = {},
                    onQuickSnooze = {},
                    onUnmute = {},
                    onDismiss = {},
                )
            },
        ),
        // 177. DofTapFocusReticleOverlay.kt
        ConcreteOverlayEntry(
            surfaceId = "dof_tap_focus_reticle_overlay",
            displayName = "DoF Tap Focus Reticle Overlay",
            relativeFilePath = "DofTapFocusReticleOverlay.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "dof_tap_focus_overlay",
            content = { _ ->
                DofTapFocusReticleOverlay(
                    cinematicLook = CinematicLookSettings(),
                    tapFocusPickMode = true,
                    captureSlot = DofTapFocusCaptureSlot.ACTIVE,
                    liveFocusDistanceMeters = 4.5f,
                    onDoneTapFocus = {},
                    onToggleTrackSubject = {},
                    modifier = Modifier.fillMaxSize(),
                )
            },
        ),
        // 178. GamepadActionWheelOverlay.kt
        ConcreteOverlayEntry(
            surfaceId = "gamepad_action_wheel_overlay",
            displayName = "Gamepad Action Wheel Overlay",
            relativeFilePath = "GamepadActionWheelOverlay.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "gamepad_action_wheel_overlay",
            content = { _ ->
                val strings = rememberActionWheelStrings()
                val slices = remember(strings) {
                    resolveActionWheelTopSlices(
                        slots = ActionWheelCategory.DEFAULT_SLOTS,
                        isSeated = false,
                        masterMuted = false,
                        micMuted = false,
                        rlva = ActionWheelRlvaPolicy(),
                        strings = strings,
                    )
                }
                Box(modifier = Modifier.fillMaxSize()) {
                    GamepadActionWheelContent(
                        wheelState = ActionWheelState(isOpen = true, highlightedSliceIndex = 0),
                        activeCategory = null,
                        activationMode = ActionWheelActivationMode.HOLD,
                        slices = slices,
                        strings = strings,
                        onSelectSlice = {},
                        onBackOrClose = {},
                        horizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
                    )
                }
            },
        ),
        // 179. TimelapseDimScreenOverlay.kt
        ConcreteOverlayEntry(
            surfaceId = "timelapse_dim_screen_overlay",
            displayName = "Timelapse Dim Screen Overlay",
            relativeFilePath = "TimelapseDimScreenOverlay.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "timelapse_dim_screen_overlay",
            content = { _ ->
                TimelapseDimScreenOverlay(
                    videoRecordingState = VideoRecordingSnapshot(
                        state = VideoRecordingState.RECORDING,
                        elapsedMs = 65_000L,
                        encodedFrames = 30,
                        captureMode = VideoCaptureMode.TIMELAPSE,
                        timelapseIntervalMs = 2_000L,
                        timelapseOutputFps = 30,
                    ),
                    onWakeScreen = {},
                    onStopCapture = {},
                )
            },
        ),
        // 180. WorldTouchCockpitDriveDeck.kt
        ConcreteOverlayEntry(
            surfaceId = "world_touch_cockpit_drive_deck",
            displayName = "World Touch Cockpit Drive Deck",
            relativeFilePath = "WorldTouchCockpitDriveDeck.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "world_touch_cockpit_drive_deck",
            content = { _ ->
                val driveInteractions = remember { TouchCockpitDriveInteractions() }
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                    horizontalAnchor = HingeSafeOverlayHorizontalAnchor.LEADING,
                    paneContentAlignment = Alignment.BottomStart,
                    paneTestTag = "world_touch_cockpit_drive_deck_hinge_pane",
                    modifier = Modifier.fillMaxSize(),
                ) {
                    TouchCockpitDrivePadColumn(
                        driveState = TouchCockpitDriveState(
                            isSeated = true,
                            scriptControls = ScriptControlState(
                                capturedMask = AgentControl.AT_POS or AgentControl.TURN_LEFT or AgentControl.TURN_RIGHT,
                                passOnMask = 0L,
                            ),
                        ),
                        driveCallbacks = TouchCockpitDriveCallbacks(),
                        driveInteractions = driveInteractions,
                    )
                }
            },
        ),
        // 181. components/ParcelStatusQuickSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "parcel_status_quick_sheet",
            displayName = "Parcel Status Quick Sheet",
            relativeFilePath = "components/ParcelStatusQuickSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "parcel_status_quick_sheet",
            rendersAsDialog = true,
            content = { _ ->
                ParcelStatusQuickSheet(
                    snapshot = ParcelStatusSnapshot.from(
                        region = RegionInfo(name = "Ahern", access = 21, handle = 1L),
                        parcel = ParcelInfo(
                            localId = 1,
                            name = "Ahern Welcome Plaza",
                            description = "Public sandbox welcome plaza",
                            areaSqm = 1024,
                            ownerId = OverlayFixtureFactory.PARTNER_ID,
                            maxPrims = 300,
                            totalPrims = 50,
                            musicUrl = "",
                            mediaUrl = "",
                            parcelFlags = 0L,
                        ),
                        agentPosition = Vec3(128f, 128f, 24f),
                        hideLocation = false,
                        isConnected = true,
                    ),
                    onDismiss = {},
                    onAboutLand = {},
                    onCopySlurl = {},
                    onAddLandmark = {},
                )
            },
        ),
        // 182. FloorplanEditorDialog.kt
        ConcreteOverlayEntry(
            surfaceId = "floorplan_editor_dialog",
            displayName = "Floorplan Editor Dialog",
            relativeFilePath = "FloorplanEditorDialog.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rootTag = "floorplan_editor_dialog",
            rendersAsDialog = true,
            content = { _ ->
                FloorplanEditorDialog(
                    mode = FloorplanEditorMode.OFFLINE,
                    gridSettings = BuildGridSettings(snapEnabled = true, gridUnitMeters = 0.5f),
                    onDismiss = {},
                    onInsertOfflineProject = {},
                )
            },
        ),
        // 183. MarketplaceComplianceSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "marketplace_compliance_sheet",
            displayName = "Marketplace Compliance Sheet",
            relativeFilePath = "MarketplaceComplianceSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "marketplace_compliance_sheet",
            rendersAsDialog = true,
            content = { _ ->
                MarketplaceComplianceReportSheet(
                    row = MarketplaceListingRow(
                        folderId = OverlayFixtureFactory.OUTFIT_FOLDER_ID,
                        folderName = "Ahern Lantern Kit v1.2",
                        listingId = 48201,
                        versionFolderId = OverlayFixtureFactory.ROOT_FOLDER_ID,
                        versionFolderCount = 1,
                        stockFolderId = null,
                        localStockCount = null,
                        slmStockCount = null,
                        status = MarketplaceListingStatus.ACTIVE,
                        editUrl = null,
                    ),
                    report = MarketplaceValidationReport(
                        listingFolderId = OverlayFixtureFactory.OUTFIT_FOLDER_ID,
                        listingFolderName = "Ahern Lantern Kit v1.2",
                        versionFolderId = OverlayFixtureFactory.ROOT_FOLDER_ID,
                        versionFolderCount = 1,
                        stockFolderId = null,
                        stockItemCount = null,
                        totalItemCount = 4,
                        findings = listOf(
                            MarketplaceValidationFinding(
                                severity = MarketplaceValidationSeverity.PASS,
                                code = MarketplaceValidationCode.VERSION_FOLDER_READY,
                            ),
                        ),
                    ),
                    isChecking = false,
                    busy = false,
                    onCreateListing = {},
                    onDismiss = {},
                )
            },
        ),
        // 184. LslScriptRevisionHistorySheet.kt
        ConcreteOverlayEntry(
            surfaceId = "lsl_script_revision_history_sheet",
            displayName = "LSL Script Revision History Sheet",
            relativeFilePath = "LslScriptRevisionHistorySheet.kt",
            archetype = OverlayArchetype.CREATIVE_STUDIO_SHEET,
            rootTag = "lsl_script_revision_history_sheet",
            rendersAsDialog = true,
            content = { _ ->
                LslScriptRevisionHistoryDialog(
                    scriptName = "AhernGreeter.lsl",
                    revisions = listOf(
                        ScriptRevision(
                            id = "rev_2",
                            scriptKey = "inv-${OverlayFixtureFactory.SCRIPT_ITEM_ID}",
                            timestampMs = OverlayFixtureFactory.BASE_EPOCH_MS,
                            kind = ScriptRevisionKind.POST_COMPILE,
                            compileOutcome = ScriptCompileOutcome.SUCCESS,
                            target = "Mono",
                            source = "default { state_entry() { llSay(0, \"Welcome to Ahern!\"); } }",
                        ),
                        ScriptRevision(
                            id = "rev_1",
                            scriptKey = "inv-${OverlayFixtureFactory.SCRIPT_ITEM_ID}",
                            timestampMs = OverlayFixtureFactory.BASE_EPOCH_MS - 3_600_000L,
                            kind = ScriptRevisionKind.AUTOSAVE,
                            compileOutcome = ScriptCompileOutcome.NONE,
                            target = "Mono",
                            source = "default { state_entry() { llSay(0, \"Hello\"); } }",
                        ),
                    ),
                    currentSource = "default { state_entry() { llSay(0, \"Welcome to Ahern Commons!\"); } }",
                    baselineSource = "default { state_entry() { llSay(0, \"Welcome to Ahern!\"); } }",
                    readOnly = false,
                    initialSelectedRevisionId = "rev_2",
                    onRollback = {},
                    onDismiss = {},
                )
            },
        ),
        // 185. VehicleCockpitOverlay.kt
        ConcreteOverlayEntry(
            surfaceId = "vehicle_cockpit_overlay",
            displayName = "Vehicle Cockpit Overlay",
            relativeFilePath = "VehicleCockpitOverlay.kt",
            archetype = OverlayArchetype.WORLD_HUD_DRAWER,
            rootTag = "vehicle_cockpit_overlay",
            content = { _ ->
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                    horizontalAnchor = HingeSafeOverlayHorizontalAnchor.LEADING,
                    paneContentAlignment = Alignment.BottomCenter,
                    paneTestTag = "vehicle_cockpit_overlay_hinge_pane",
                    modifier = Modifier.fillMaxSize(),
                ) {
                    VehicleCockpitOverlay(
                        controlState = VehicleCockpitControlState(),
                        telemetry = VehicleTelemetrySnapshot(
                            horizontalSpeedMps = 12.4f,
                            headingDegrees = 90,
                            altitudeMeters = 45.2f,
                        ),
                        borderGuard = RegionBorderGuardState(),
                        inputEnabled = true,
                        recessed = false,
                        onToggleThrottleLatch = {},
                        onPulseGearStep = {},
                        onStopThrottle = {},
                        onToggleThrottleMode = {},
                        onNudgeSteeringTrim = {},
                        onCenterSteeringTrim = {},
                        onToggleAutoSlow = {},
                        onSwitchToStandardPad = {},
                        onReleaseScriptControls = {},
                    )
                }
            },
        ),
        // 186. ExplorationPassportSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "exploration_passport_sheet",
            displayName = "Exploration Passport Sheet",
            relativeFilePath = "ExplorationPassportSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "exploration_passport_sheet",
            rendersAsDialog = true,
            content = { _ ->
                ExplorationPassportSheet(
                    summary = ExplorationProgressSummary(
                        totalUniqueRegions = 28,
                        totalVisits = 64,
                        continents = listOf(
                            ExplorationContinentProgress(
                                id = ExplorationContinentId.BELLISSERIA,
                                visitedCount = 16,
                                targetCount = 40,
                            ),
                            ExplorationContinentProgress(
                                id = ExplorationContinentId.MAINLAND,
                                visitedCount = 12,
                                targetCount = 60,
                            ),
                        ),
                    ),
                    recentTrail = listOf(
                        VisitedRegionRecord(
                            gridX = 1000,
                            gridY = 1000,
                            regionName = "Ahern",
                            firstVisitedEpochMs = OverlayFixtureFactory.BASE_EPOCH_MS - 86_400_000L,
                            lastVisitedEpochMs = OverlayFixtureFactory.BASE_EPOCH_MS,
                            visitCount = 5,
                        ),
                        VisitedRegionRecord(
                            gridX = 1024,
                            gridY = 1012,
                            regionName = "Bellisseria Fairgrounds",
                            firstVisitedEpochMs = OverlayFixtureFactory.BASE_EPOCH_MS - 172_800_000L,
                            lastVisitedEpochMs = OverlayFixtureFactory.BASE_EPOCH_MS - 3_600_000L,
                            visitCount = 2,
                        ),
                    ),
                    onSelectRegion = {},
                    onDismiss = {},
                )
            },
        ),
        // 187. IncidentEvidenceLockerSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "incident_evidence_locker_sheet",
            displayName = "Incident Evidence Locker Sheet",
            relativeFilePath = "IncidentEvidenceLockerSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "incident_evidence_locker_sheet",
            rendersAsDialog = true,
            content = { host ->
                IncidentEvidenceLockerSheet(
                    host = host,
                    onDismiss = {},
                )
            },
        ),
        // 188. InventoryGiftBundleComposerSheet.kt
        ConcreteOverlayEntry(
            surfaceId = "inventory_gift_bundle_composer_sheet",
            displayName = "Inventory Gift Bundle Composer Sheet",
            relativeFilePath = "InventoryGiftBundleComposerSheet.kt",
            archetype = OverlayArchetype.CONTENT_READER_SHEET,
            rootTag = "inventory_gift_bundle_sheet",
            rendersAsDialog = true,
            content = { host ->
                InventoryGiftBundleComposerSheet(
                    targets = listOf(InventoryTarget.Item(OverlayFixtureFactory.sampleLandmarkItem())),
                    inv = host.session.inventory.value,
                    host = host,
                    mutationGate = InventoryMutationGateState(isConnected = true, isBusy = false),
                    onDismiss = {},
                    onDeliverySuccess = { _, _ -> },
                )
            },
        ),
    ) + OverlayRegistryEmbeddedEntries.ENTRIES
}
