package app.linkpoint.viewer.ui

import android.content.ClipData
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryItemPropertiesUpdate
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ParcelDirectoryInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.LandmarkAssetData
import app.linkpoint.viewer.PreTeleportOrigin
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusText
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.viewportBoundedAspectRatio
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.feature.inventory.R as FeatureInventoryR

private sealed interface LandmarkParcelLoadState {
    data object Idle : LandmarkParcelLoadState
    data object Loading : LandmarkParcelLoadState
    data class Loaded(val info: ParcelDirectoryInfo) : LandmarkParcelLoadState
    data object Unavailable : LandmarkParcelLoadState
}

@Composable
private fun LandmarkSummaryRow(
    label: String,
    value: String,
    valueTestTag: String,
    tabularNumbers: Boolean = false,
    secondaryValueStyle: Boolean = false,
    highlightValue: Boolean = false,
    onClick: (() -> Unit)? = null,
    rowTestTag: String? = null,
    rowContentDescription: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val rowModifier = Modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 48.dp)
        .let { base ->
            if (rowTestTag != null) base.testTag(rowTestTag) else base
        }
        .let { base ->
            if (onClick != null) {
                base.clickable(
                    role = Role.Button,
                    onClickLabel = rowContentDescription,
                    onClick = onClick,
                )
            } else {
                base
            }
        }
        .let { base ->
            if (rowContentDescription != null) {
                base.semantics { contentDescription = rowContentDescription }
            } else {
                base
            }
        }
        .padding(
            horizontal = LocalLinkpointDensity.current.sectionSpacing,
            vertical = LocalLinkpointDensity.current.menuItemHorizontalPadding,
        )
    Row(
        modifier = rowModifier,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = cs.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(
                LocalLinkpointLook.current.densityTokens.microSpacing,
                Alignment.End,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = value,
                style = when {
                    secondaryValueStyle -> MaterialTheme.typography.bodySmall
                    tabularNumbers -> MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum")
                    else -> MaterialTheme.typography.bodyMedium
                },
                color = when {
                    highlightValue -> cs.primary
                    secondaryValueStyle -> cs.onSurfaceVariant
                    else -> cs.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .testTag(valueTestTag),
            )
            if (onClick != null) {
                Icon(
                    imageVector = LinkpointIcons.Nav.ChevronRight,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

private fun landmarkMaturityBadgeStyle(
    maturityLabel: String,
    cs: ColorScheme,
): Pair<Color, Color> = when (maturityLabel) {
    "Adult" -> cs.errorContainer to cs.onErrorContainer
    "Moderate" -> cs.secondaryContainer to cs.onSecondaryContainer
    else -> cs.tertiaryContainer to cs.onTertiaryContainer
}

@Composable
private fun localizedParcelMaturityLabel(maturityLabel: String): String = when (maturityLabel) {
    "Adult" -> stringResource(FeatureInventoryR.string.inventory_landmark_maturity_adult)
    "Moderate" -> stringResource(FeatureInventoryR.string.inventory_landmark_maturity_moderate)
    else -> stringResource(FeatureInventoryR.string.inventory_landmark_maturity_general)
}

@Composable
private fun LandmarkParcelSnapshotCard(
    host: ViewerHost,
    snapshotId: UUID,
    snapshotCd: String,
    localizedMaturity: String,
    maturityCd: String,
    badgeBg: Color,
    badgeFg: Color,
    modifier: Modifier = Modifier,
) {
    val look = LocalLinkpointLook.current
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = look.cardShape,
        modifier = modifier
            .viewportBoundedAspectRatio(ratio = 16f / 9f, compactHeightFraction = 0.42f, minHeight = 140.dp)
            .testTag("inventory_landmark_inspector_parcel_snapshot_card"),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            InventoryThumbnailPreview(
                host = host,
                textureId = snapshotId,
                contentDescription = snapshotCd,
                fallbackIcon = LinkpointIcons.World.LocationPlace,
                modifier = Modifier.matchParentSize(),
                imageTestTag = "inventory_landmark_inspector_parcel_snapshot_image",
                placeholderTestTag = "inventory_landmark_inspector_parcel_snapshot_placeholder",
            )
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                shape = look.badgeShape,
                containerColor = badgeBg,
                contentColor = badgeFg,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(LocalLinkpointDensity.current.cardPadding)
                    .semantics(mergeDescendants = true) { contentDescription = maturityCd }
                    .testTag("inventory_landmark_inspector_maturity_badge"),
            ) {
                Text(
                    text = localizedMaturity,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(
                        horizontal = LocalLinkpointDensity.current.controlHorizontalPadding,
                        vertical = LocalLinkpointDensity.current.microSpacing,
                    ),
                )
            }
        }
    }
}

@Composable
private fun LandmarkParcelHeaderSection(
    parcelLoadState: LandmarkParcelLoadState,
    host: ViewerHost,
    savedName: String,
    contentCs: ColorScheme,
) {
    when (parcelLoadState) {
        is LandmarkParcelLoadState.Loaded -> {
            val info = parcelLoadState.info
            val localizedMaturity = localizedParcelMaturityLabel(info.maturityLabel)
            val maturityCd = stringResource(
                FeatureInventoryR.string.inventory_landmark_maturity_badge_cd,
                localizedMaturity,
            )
            val (badgeBg, badgeFg) = landmarkMaturityBadgeStyle(info.maturityLabel, contentCs)
            val snapshotCd = stringResource(
                FeatureInventoryR.string.inventory_landmark_parcel_snapshot_cd,
                info.name.ifBlank { savedName },
            )
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                LandmarkParcelSnapshotCard(
                    host = host,
                    snapshotId = info.snapshotId,
                    snapshotCd = snapshotCd,
                    localizedMaturity = localizedMaturity,
                    maturityCd = maturityCd,
                    badgeBg = badgeBg,
                    badgeFg = badgeFg,
                )
            }
            if (info.description.isNotBlank()) {
                Text(
                    text = info.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("inventory_landmark_inspector_parcel_description"),
                )
            }
        }

        LandmarkParcelLoadState.Loading -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("inventory_landmark_inspector_parcel_loading"),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CrystalLoader(
                    size = 16.dp,
                    variant = CrystalLoaderVariant.Inline,
                    contentDescription = null,
                )
                Text(
                    text = stringResource(FeatureInventoryR.string.inventory_landmark_parcel_loading),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                )
            }
        }

        LandmarkParcelLoadState.Unavailable -> {
            Text(
                text = stringResource(FeatureInventoryR.string.inventory_landmark_parcel_unavailable),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("inventory_landmark_inspector_parcel_unavailable"),
            )
        }

        LandmarkParcelLoadState.Idle -> Unit
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InventoryLandmarkInspectorSheet(
    landmark: InventoryItem,
    inv: InventoryState,
    host: ViewerHost,
    onDismiss: () -> Unit,
    onNotice: (String) -> Unit = {},
    fetchLandmarkAssetOverride: (suspend (UUID) -> LandmarkAssetData?)? = null,
    resolveRemoteParcelIdOverride: (suspend (Float, Float, Float, UUID?, Long?) -> UUID?)? = null,
    requestParcelInfoOverride: (suspend (UUID) -> ParcelDirectoryInfo?)? = null,
    renameInventoryItemOverride: (suspend (UUID, String) -> Unit)? = null,
    updateInventoryItemPropertiesOverride: (suspend (UUID, InventoryItemPropertiesUpdate) -> Unit)? = null,
) {
    val look = LocalLinkpointLook.current
    val clipboard = LocalClipboard.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connectionState == ConnectionState.CONNECTED
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val inventoryLockedByRlva = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canOpenInventory()
    }
    val favoriteLandmarks by host.session.favoriteLandmarks.collectAsStateWithLifecycle()
    val resolvedLandmarks by host.session.resolvedLandmarks.collectAsStateWithLifecycle()
    val mapBlocks by host.session.mapBlocks.collectAsStateWithLifecycle()
    val currentRegion by host.session.region.collectAsStateWithLifecycle()

    val editableTarget = remember(inv, landmark) {
        PlacesUiLogic.resolveEditableLandmarkTarget(landmark, inv)
    }
    val resolvedItem = remember(inv, landmark) { inv.resolveItem(landmark) }
    val assetId = resolvedItem.assetId ?: landmark.assetId
    val canToggleFavorite = remember(landmark, inv) {
        PlacesUiLogic.canToggleLandmarkFavorite(landmark, inv)
    }
    val canEditLandmark = remember(landmark, editableTarget, inv, isConnected, inventoryLockedByRlva) {
        isConnected &&
            !inventoryLockedByRlva &&
            editableTarget.canOwnerModify &&
            PlacesUiLogic.canToggleLandmarkFavorite(landmark, inv) &&
            PlacesUiLogic.canMutateLandmark(landmark, inv)
    }
    val isPinned = remember(landmark, favoriteLandmarks, inv) {
        PlacesUiLogic.isLandmarkPinned(landmark, favoriteLandmarks, inv)
    }
    val cachedNow = remember(landmark, inv, resolvedLandmarks) {
        PlacesUiLogic.resolveCachedLandmarkDestination(landmark, inv, resolvedLandmarks)
    }

    var resolvedDestination by remember(landmark.id, assetId) { mutableStateOf(cachedNow) }
    var fetchedAssetData by remember(landmark.id, assetId) { mutableStateOf<LandmarkAssetData?>(null) }
    var isResolving by remember(landmark.id, assetId) { mutableStateOf(cachedNow == null) }
    var copiedSlurl by remember(landmark.id, assetId) { mutableStateOf(false) }

    // Inline editing state
    var savedName by remember(landmark.id, editableTarget.id, editableTarget.name) {
        mutableStateOf(editableTarget.name)
    }
    var savedDescription by remember(landmark.id, editableTarget.id, editableTarget.description) {
        mutableStateOf(editableTarget.description)
    }
    var isEditing by rememberSaveable(landmark.id, editableTarget.id) { mutableStateOf(false) }
    var nameDraft by rememberSaveable(landmark.id, editableTarget.id) {
        mutableStateOf(editableTarget.name.take(PlacesUiLogic.MAX_LANDMARK_NAME_LENGTH))
    }
    var notesDraft by rememberSaveable(landmark.id, editableTarget.id) {
        mutableStateOf(editableTarget.description.take(PlacesUiLogic.MAX_LANDMARK_DESCRIPTION_LENGTH))
    }
    var isSavingEdit by remember(landmark.id, editableTarget.id) { mutableStateOf(false) }

    LaunchedEffect(canEditLandmark) {
        if (!canEditLandmark && isEditing) {
            isEditing = false
        }
    }

    // Remote parcel resolution state
    var parcelLoadState by remember(landmark.id, assetId) {
        mutableStateOf<LandmarkParcelLoadState>(LandmarkParcelLoadState.Idle)
    }

    val effectiveResolved = resolvedDestination ?: cachedNow
    val resolvedRecord = resolvedLandmarks[landmark.id] ?: resolvedLandmarks[resolvedItem.id]
    val effectiveRegionId = effectiveResolved?.regionId
        ?: resolvedRecord?.regionId
        ?: fetchedAssetData?.regionId
    val effectiveRegionHandle = effectiveResolved?.regionHandle
        ?: resolvedRecord?.regionHandle
        ?: fetchedAssetData?.regionHandle
    val effectiveLocalX = effectiveResolved?.destination?.x?.toFloat()
        ?: resolvedRecord?.localX
        ?: fetchedAssetData?.localX
        ?: 128f
    val effectiveLocalY = effectiveResolved?.destination?.y?.toFloat()
        ?: resolvedRecord?.localY
        ?: fetchedAssetData?.localY
        ?: 128f
    val effectiveLocalZ = effectiveResolved?.destination?.z?.toFloat()
        ?: resolvedRecord?.localZ
        ?: fetchedAssetData?.localZ
        ?: 25f

    val slurlCopiedMsg = stringResource(ViewerResourceBridge.stringResByName("world_places_slurl_copied", "SLurl copied to clipboard"))
    val landmarkUpdatedMsg = stringResource(FeatureInventoryR.string.inventory_landmark_edit_saved_notice)
    val landmarkUpdateFailedMsg = stringResource(FeatureInventoryR.string.inventory_landmark_edit_failed_notice)
    val unknownPlaceholder = "—"

    LaunchedEffect(landmark.id, assetId) {
        if (cachedNow != null) {
            resolvedDestination = cachedNow
            isResolving = false
            return@LaunchedEffect
        }
        isResolving = true
        try {
            val baseFetch = fetchLandmarkAssetOverride ?: host.session::fetchLandmarkAsset
            resolvedDestination = PlacesUiLogic.resolveLandmarkDestination(
                item = landmark,
                inv = inv,
                resolvedLandmarks = resolvedLandmarks,
                mapBlocks = mapBlocks,
                currentRegion = currentRegion,
                fetchLandmarkAsset = { id ->
                    baseFetch(id)?.also { fetchedAssetData = it }
                },
            )
        } finally {
            isResolving = false
        }
    }

    LaunchedEffect(
        landmark.id,
        assetId,
        isConnected,
        isResolving,
        effectiveRegionId,
        effectiveRegionHandle,
        effectiveLocalX,
        effectiveLocalY,
        effectiveLocalZ,
    ) {
        if (!isConnected) {
            parcelLoadState = LandmarkParcelLoadState.Idle
            return@LaunchedEffect
        }
        val validRegionId = effectiveRegionId?.takeUnless { it == Messages.NULL_UUID }
        val validRegionHandle = effectiveRegionHandle?.takeIf { it != 0L }
        if (validRegionId == null && validRegionHandle == null) {
            parcelLoadState = if (isResolving) {
                LandmarkParcelLoadState.Idle
            } else {
                LandmarkParcelLoadState.Unavailable
            }
            return@LaunchedEffect
        }
        parcelLoadState = LandmarkParcelLoadState.Loading
        try {
            val resolveParcelIdFn = resolveRemoteParcelIdOverride ?: host.session::resolveRemoteParcelId
            val requestParcelInfoFn = requestParcelInfoOverride ?: host.session::requestParcelInfo
            val parcelId = resolveParcelIdFn(
                effectiveLocalX,
                effectiveLocalY,
                effectiveLocalZ,
                validRegionId,
                validRegionHandle,
            )
            if (parcelId == null || parcelId == Messages.NULL_UUID) {
                parcelLoadState = LandmarkParcelLoadState.Unavailable
                return@LaunchedEffect
            }
            val info = requestParcelInfoFn(parcelId)
            parcelLoadState = if (info != null) {
                LandmarkParcelLoadState.Loaded(info)
            } else {
                LandmarkParcelLoadState.Unavailable
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            parcelLoadState = LandmarkParcelLoadState.Unavailable
        }
    }

    val loadedParcelInfo = (parcelLoadState as? LandmarkParcelLoadState.Loaded)?.info
    val ownerId = loadedParcelInfo?.ownerId?.takeUnless { it == Messages.NULL_UUID }
    val resolvedOwnerNames = rememberResolvedAgentNames(host, ownerId)
    val fallbackResidentLabel = stringResource(ViewerResourceBridge.stringResByName("notif_fallback_resident", "Resident"))
    val ownerDisplayName = remember(ownerId, resolvedOwnerNames, fallbackResidentLabel) {
        if (ownerId == null) {
            unknownPlaceholder
        } else {
            resolvedOwnerNames.resolveAgentName(ownerId, fallback = fallbackResidentLabel)
        }
    }

    val editToggleCd = stringResource(
        if (isEditing) {
            FeatureInventoryR.string.inventory_landmark_edit_cancel_cd
        } else {
            FeatureInventoryR.string.inventory_landmark_edit_cd
        },
    )

    ThemedBottomSheet(
        onDismissRequest = { if (!isSavingEdit) onDismiss() },
        canDismiss = !isSavingEdit,
        title = stringResource(FeatureInventoryR.string.inventory_landmark_about_title),
        enableReaderTypographyToggle = true,
        scrollableBody = true,
        modifier = Modifier.testTag("inventory_landmark_confirm_dialog"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        headerActions = if (canEditLandmark) {
            {
                ThemedIconButton(
                    onClick = {
                        if (isEditing) {
                            nameDraft = savedName.take(PlacesUiLogic.MAX_LANDMARK_NAME_LENGTH)
                            notesDraft = savedDescription.take(PlacesUiLogic.MAX_LANDMARK_DESCRIPTION_LENGTH)
                            isEditing = false
                        } else {
                            nameDraft = savedName.take(PlacesUiLogic.MAX_LANDMARK_NAME_LENGTH)
                            notesDraft = savedDescription.take(PlacesUiLogic.MAX_LANDMARK_DESCRIPTION_LENGTH)
                            isEditing = true
                        }
                    },
                    enabled = !isSavingEdit,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("inventory_landmark_inspector_edit_toggle"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Edit,
                        contentDescription = editToggleCd,
                        tint = if (isEditing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            null
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = LocalLinkpointDensity.current.sectionSpacing,
                    vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                ),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            // 1. Remote Parcel Snapshot & Maturity Badge (or loading/unavailable notice)
            LandmarkParcelHeaderSection(
                parcelLoadState = parcelLoadState,
                host = host,
                savedName = savedName,
                contentCs = contentCs,
            )

            // 2. Landmark Title & Notes (Read View or Inline Edit View)
            if (isEditing && canEditLandmark) {
                val sanitizedDraftName = PlacesUiLogic.sanitizeLandmarkName(nameDraft)
                val canSave = canEditLandmark && !isSavingEdit && sanitizedDraftName.isNotEmpty()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("inventory_landmark_inspector_edit_form"),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    val nameEmptyError = stringResource(FeatureInventoryR.string.inventory_landmark_edit_name_empty_error)
                    ThemedTextField(
                        value = nameDraft,
                        onValueChange = { nameDraft = it.take(PlacesUiLogic.MAX_LANDMARK_NAME_LENGTH) },
                        label = { Text(stringResource(ViewerResourceBridge.stringResByName("world_map_bookmark_name_label", "Landmark name"))) },
                        singleLine = true,
                        isError = sanitizedDraftName.isEmpty(),
                        enabled = !isSavingEdit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .worldTextInputFocus(host.worldInput)
                            .linkpointFieldError(nameEmptyError.takeIf { sanitizedDraftName.isEmpty() })
                            .testTag("inventory_landmark_inspector_name_input"),
                    )
                    if (sanitizedDraftName.isEmpty()) {
                        ThemedInlineStatusText(
                            text = nameEmptyError,
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.error,
                            liveRegionMode = LiveRegionMode.Polite,
                            modifier = Modifier.fillMaxWidth().testTag("inventory_landmark_inspector_name_error"),
                        )
                    }
                    ThemedTextField(
                        value = notesDraft,
                        onValueChange = { notesDraft = it.take(PlacesUiLogic.MAX_LANDMARK_DESCRIPTION_LENGTH) },
                        label = {
                            Text(stringResource(FeatureInventoryR.string.inventory_landmark_edit_notes_label))
                        },
                        minLines = 2,
                        maxLines = 4,
                        enabled = !isSavingEdit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("inventory_landmark_inspector_notes_input"),
                    )
                    ThemedFlowActionRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(
                            LocalLinkpointLook.current.densityTokens.listSpacing,
                            Alignment.End,
                        ),
                        verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                    ) {
                        ThemedButton(
                            onClick = {
                                nameDraft = savedName.take(PlacesUiLogic.MAX_LANDMARK_NAME_LENGTH)
                                notesDraft = savedDescription.take(PlacesUiLogic.MAX_LANDMARK_DESCRIPTION_LENGTH)
                                isEditing = false
                            },
                            enabled = !isSavingEdit,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_landmark_inspector_edit_cancel"),
                        ) {
                            Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
                        }
                        ThemedButton(
                            onClick = {
                                val cleanName = PlacesUiLogic.sanitizeLandmarkName(nameDraft)
                                val cleanDesc = PlacesUiLogic.sanitizeLandmarkDescription(notesDraft)
                                if (cleanName.isEmpty() || !canEditLandmark || isSavingEdit) return@ThemedButton
                                isSavingEdit = true
                                scope.launch {
                                    try {
                                        val renameFn = renameInventoryItemOverride ?: host.session::renameInventoryItemAsync
                                        val updatePropsFn = updateInventoryItemPropertiesOverride ?: { id, update ->
                                            val _ = host.session.updateInventoryItemPropertiesAsync(
                                                itemId = id,
                                                update = update,
                                            )
                                        }
                                        if (cleanDesc == savedDescription) {
                                            renameFn(editableTarget.id, cleanName)
                                        } else {
                                            updatePropsFn(
                                                editableTarget.id,
                                                InventoryItemPropertiesUpdate(
                                                    name = cleanName,
                                                    description = cleanDesc,
                                                ),
                                            )
                                        }
                                        val linkedIdsToRename = LinkedHashSet<UUID>()
                                        if (landmark.id != editableTarget.id && cleanName != landmark.name) {
                                            linkedIdsToRename += landmark.id
                                        }
                                        for (fav in favoriteLandmarks) {
                                            if (fav.id != editableTarget.id &&
                                                inv.resolveItem(fav).id == editableTarget.id &&
                                                fav.name != cleanName
                                            ) {
                                                linkedIdsToRename += fav.id
                                            }
                                        }
                                        for (linkId in linkedIdsToRename) {
                                            try {
                                                renameFn(linkId, cleanName)
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (_: Exception) {
                                                // Favorite link rename is best-effort after target update succeeds.
                                            }
                                        }
                                        savedName = cleanName
                                        savedDescription = cleanDesc
                                        nameDraft = cleanName
                                        notesDraft = cleanDesc
                                        isEditing = false
                                        onNotice(landmarkUpdatedMsg)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        onNotice(
                                            e.toUserFacingError(
                                                context = ctx,
                                                fallbackMessage = landmarkUpdateFailedMsg,
                                            ),
                                        )
                                    } finally {
                                        isSavingEdit = false
                                    }
                                }
                            },
                            enabled = canSave,
                            variant = ThemedButtonVariant.TONAL,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_landmark_inspector_edit_save"),
                        ) {
                            Text(stringResource(ViewerResourceBridge.stringResByName("world_map_bookmark_save", "Save")))
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.World.LocationPlace,
                            contentDescription = null,
                            tint = contentCs.primary,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(20.dp),
                        )
                        Text(
                            text = savedName,
                            style = MaterialTheme.typography.titleMedium,
                            color = contentCs.onSurface,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("inventory_landmark_inspector_title"),
                        )
                    }
                    if (savedDescription.isNotBlank()) {
                        Text(
                            text = savedDescription,
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier
                                .padding(start = LocalLinkpointDensity.current.controlHorizontalPadding + LocalLinkpointDensity.current.listSpacing)
                                .testTag("inventory_landmark_inspector_notes"),
                        )
                    }
                }
            }

            // 3. Unified Destination & Parcel Details Card
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = look.cardShape,
                containerColor = contentCs.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (isResolving) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = LocalLinkpointDensity.current.sectionSpacing,
                                    vertical = LocalLinkpointDensity.current.cardPadding,
                                )
                                .testTag("inventory_landmark_inspector_loading"),
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CrystalLoader(
                                size = 16.dp,
                                variant = CrystalLoaderVariant.Inline,
                                contentDescription = null,
                            )
                            Text(
                                text = stringResource(ViewerResourceBridge.stringResByName("world_map_landmarks_resolving", "Resolving coordinates…")),
                                style = MaterialTheme.typography.bodySmall,
                                color = contentCs.onSurfaceVariant,
                            )
                        }
                        ThemedHorizontalDivider()
                    }
                    if (loadedParcelInfo != null) {
                        val ownerRowCd = if (ownerId != null) {
                            stringResource(
                                FeatureInventoryR.string.inventory_landmark_owner_profile_cd,
                                ownerDisplayName,
                            )
                        } else {
                            null
                        }
                        LandmarkSummaryRow(
                            label = stringResource(FeatureInventoryR.string.inventory_landmark_owner_label),
                            value = ownerDisplayName,
                            valueTestTag = "inventory_landmark_inspector_owner_value",
                            onClick = if (ownerId != null) {
                                {
                                    onDismiss()
                                    host.openProfile(ownerId, ownerDisplayName)
                                }
                            } else {
                                null
                            },
                            rowTestTag = "inventory_landmark_inspector_owner_row",
                            rowContentDescription = ownerRowCd,
                        )
                        ThemedHorizontalDivider()
                        val areaText = if (loadedParcelInfo.actualArea > 0) {
                            stringResource(
                                FeatureInventoryR.string.inventory_landmark_area_value,
                                LocaleFormatters.formatInteger(loadedParcelInfo.actualArea),
                            )
                        } else {
                            unknownPlaceholder
                        }
                        LandmarkSummaryRow(
                            label = stringResource(FeatureInventoryR.string.inventory_landmark_area_label),
                            value = areaText,
                            valueTestTag = "inventory_landmark_inspector_area",
                            tabularNumbers = true,
                        )
                        ThemedHorizontalDivider()
                        LandmarkSummaryRow(
                            label = stringResource(FeatureInventoryR.string.inventory_landmark_traffic_label),
                            value = LocaleFormatters.formatInteger(loadedParcelInfo.dwell.roundToInt().coerceAtLeast(0)),
                            valueTestTag = "inventory_landmark_inspector_traffic",
                            tabularNumbers = true,
                        )
                        ThemedHorizontalDivider()
                    }
                    LandmarkSummaryRow(
                        label = stringResource(ViewerResourceBridge.stringResByName("world_area_search_range_region", "Region")),
                        value = effectiveResolved?.destination?.region
                            ?: loadedParcelInfo?.simName?.takeIf { it.isNotBlank() }
                            ?: unknownPlaceholder,
                        valueTestTag = "inventory_landmark_inspector_region",
                    )
                    ThemedHorizontalDivider()
                    LandmarkSummaryRow(
                        label = stringResource(FeatureInventoryR.string.inventory_landmark_coordinates_label),
                        value = effectiveResolved?.destination?.let { "${it.x}, ${it.y}, ${it.z}" }
                            ?: unknownPlaceholder,
                        valueTestTag = "inventory_landmark_inspector_coordinates",
                        tabularNumbers = true,
                    )
                    ThemedHorizontalDivider()
                    LandmarkSummaryRow(
                        label = stringResource(ViewerResourceBridge.stringResByName("qr_summary_slurl", "SLurl")),
                        value = effectiveResolved?.slurl ?: unknownPlaceholder,
                        valueTestTag = "inventory_landmark_inspector_slurl",
                        secondaryValueStyle = effectiveResolved?.slurl == null,
                        highlightValue = effectiveResolved?.slurl != null,
                    )
                }
            }

            if (assetId == null) {
                Text(
                    text = stringResource(FeatureInventoryR.string.social_info_landmark_no_destination_asset),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.error,
                    modifier = Modifier.testTag("inventory_landmark_inspector_no_asset"),
                )
            } else if (!isResolving && effectiveResolved == null) {
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("world_places_landmark_unresolved", "Landmark coordinates are not available yet.")),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("inventory_landmark_inspector_unresolved"),
                )
            }

            // 4. Primary Full-width Teleport Button
            ThemedButton(
                onClick = {
                    onDismiss()
                    if (assetId != null) {
                        val dest = effectiveResolved?.destination
                        host.requestPreTeleportLandmark(
                            assetId = assetId,
                            landmarkName = savedName,
                            regionName = dest?.region ?: resolvedRecord?.regionName,
                            x = dest?.x ?: resolvedRecord?.localX?.toInt(),
                            y = dest?.y ?: resolvedRecord?.localY?.toInt(),
                            z = dest?.z ?: resolvedRecord?.localZ?.toInt(),
                            gridX = resolvedRecord?.gridX,
                            gridY = resolvedRecord?.gridY,
                            origin = PreTeleportOrigin.LANDMARK_INSPECTOR,
                        )
                    }
                },
                enabled = assetId != null,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_landmark_inspector_teleport"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.World.NearMe,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                Text(stringResource(ViewerResourceBridge.stringResByName("social_info_teleport", "Teleport")))
            }

            // 5. Secondary Outlined Action Buttons
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedButton(
                    onClick = {
                        val dest = effectiveResolved?.destination ?: return@ThemedButton
                        onDismiss()
                        host.openLocationOnMap(dest)
                    },
                    enabled = effectiveResolved != null,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_landmark_inspector_show_on_map"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Nav.WorldMap,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(stringResource(ViewerResourceBridge.stringResByName("world_places_action_show_on_map", "Show on Map")))
                    }
                }

                ThemedButton(
                    onClick = {
                        val slurl = effectiveResolved?.slurl ?: return@ThemedButton
                        scope.launch {
                            clipboard.setClipEntry(
                                ClipData.newPlainText("SLurl", slurl).toClipEntry(),
                            )
                        }
                        copiedSlurl = true
                        onNotice(slurlCopiedMsg)
                    },
                    enabled = effectiveResolved != null,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_landmark_inspector_copy_slurl"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Copy,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            stringResource(
                                if (copiedSlurl) {
                                    FeatureInventoryR.string.inventory_landmark_slurl_copied_label
                                } else {
                                    ViewerResourceBridge.stringResByName("world_places_action_copy_slurl", "Copy SLurl")
                                },
                            ),
                        )
                    }
                }

                if (canToggleFavorite) {
                    ThemedButton(
                        onClick = {
                            if (isPinned) {
                                host.session.unpinLandmarkFromFavorites(landmark.id)
                                onNotice(ctx.getString(ViewerResourceBridge.stringResByName("inventory_landmark_unpinned_notice", "Removed \\\"%1\$s\\\" from Favorites."), savedName))
                            } else {
                                host.session.pinLandmarkToFavorites(landmark.id)
                                onNotice(ctx.getString(ViewerResourceBridge.stringResByName("inventory_landmark_pinned_notice", "Pinned \\\"%1\$s\\\" to Favorites."), savedName))
                            }
                        },
                        enabled = isConnected,
                        variant = ThemedButtonVariant.OUTLINED,
                        checked = isPinned,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_landmark_inspector_favorite"),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Favorite,
                                contentDescription = null,
                                tint = if (isPinned) contentCs.primary else contentCs.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                stringResource(
                                    if (isPinned) {
                                        FeatureInventoryR.string.inventory_landmark_unpin_from_favorites
                                    } else {
                                        ViewerResourceBridge.stringResByName("world_map_bookmark_pin_to_favorites", "Pin to Favorites")
                                    },
                                ),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
        }
    }
}
