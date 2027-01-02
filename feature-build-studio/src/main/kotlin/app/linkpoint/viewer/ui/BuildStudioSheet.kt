package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.audio.LocalSoundAudition
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.ParticlePreviewOverride
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SoundRadiusPreviewOverride
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableTwoPaneLayout
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedSelectionActionBar
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.ThemedToolPanelCollapseButton
import app.linkpoint.viewer.ui.components.ThemedUndoRedoHeaderActions
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR

/**
 * Full Second Life / OpenSim Build Studio panel:
 * - Create / Rez primitives in front of the avatar + Multi-select & Link/Delink
 * - Object transforms (Position, Size, Rotation deg), Quick Permissions, flags, For Sale
 * - Permissions (Group, Everyone, Next Owner) with SL permission mask guardrails
 * - Shape parameters (cuts, hollow, twist, taper, shear, revolutions)
 * - Face Texture & Material parameters (UUID, RGBA tint, repeat U/V, offset U/V, rotation, glow, fullbright)
 * - Contents (Task Inventory: New Script, Add Item, Edit Script, Read Notecard, Remove)
 */
@Composable
fun BuildStudioSheet(
    host: ViewerHost,
    selectedObject: SimObject?,
    modifier: Modifier = Modifier,
    initialFaceIndex: Int = -1,
    initialTab: BuildStudioTab = if (selectedObject == null) BuildStudioTab.CREATE else BuildStudioTab.OBJECT,
    multiSelectEnabled: Boolean = false,
    selectedLocalIds: List<Long> = selectedObject?.let { listOf(it.localId) } ?: emptyList(),
    editLinkedEnabled: Boolean = false,
    onToggleMultiSelect: (Boolean) -> Unit = {},
    onToggleEditLinked: (Boolean) -> Unit = {},
    onSelectObject: (SimObject) -> Unit = {},
    onFocusCamera: (CameraFocusTarget) -> Unit = { host.focusCameraTarget.value = it },
    onSelectTab: (BuildStudioTab) -> Unit = {},
    onLinkSelected: () -> Unit = {},
    onClearMultiSelect: () -> Unit = {},
    onClose: () -> Unit,
    embeddedInSheet: Boolean = false,
    collapsedOverride: Boolean? = null,
    onToggleCollapsedOverride: (() -> Unit)? = null,
    externalBatchPositionHistory: BuildBatchPositionHistory? = null,
    externalTransformSyncRevision: Int = 0,
    onCaptureViewportBitmap: (suspend () -> Bitmap?)? = null,
    onStartFaceDropper: (() -> Unit)? = null,
    externalStatusBanner: Pair<Int, BuildStudioStatus>? = null,
    selectionModes: BuildStudioSelectionModes = BuildStudioSelectionModes(),
    onUpdateArrayGhostPreview: (app.linkpoint.core.scene.ProceduralArrayGhostPreview?) -> Unit = {},
    onUpdateSitTargetGhostPreview: (app.linkpoint.core.scene.SitTargetGhostPreview?) -> Unit = {},
    onUpdateParticlePreview: (ParticlePreviewOverride?) -> Unit = {},
    onUpdateSoundAudition: (LocalSoundAudition?) -> Unit = {},
    onUpdateSoundRadiusPreview: (SoundRadiusPreviewOverride?) -> Unit = {},
    includePanelChrome: Boolean = true,
    selectedReferenceLocalId: Long? = null,
    onSelectReferenceLocalId: ((Long) -> Unit)? = null,
) {
    val state = rememberBuildStudioSheetState(
        host = host,
        selectedObject = selectedObject,
        initialTab = initialTab,
        selectedLocalIds = selectedLocalIds,
        collapsedOverride = collapsedOverride,
        onToggleCollapsedOverride = onToggleCollapsedOverride,
        externalBatchPositionHistory = externalBatchPositionHistory,
        externalTransformSyncRevision = externalTransformSyncRevision,
        externalStatusBanner = externalStatusBanner,
    )
    DisposableEffect(state.sectionState) {
        onDispose { state.sectionState.reset() }
    }
    val handleClose: () -> Unit = {
        state.sectionState.reset()
        onClose()
    }
    val requestClose: () -> Unit = {
        if (state.canDismissNow()) {
            handleClose()
        }
    }

    val panelBody: @Composable ColumnScope.() -> Unit = {
        val adaptiveSheetSpec = LocalAdaptiveSheetSpec.current
        if (!includePanelChrome && state.hasUnsavedEdits) {
            StudioUnsavedEditsBadge(testTag = "build_studio_unsaved_indicator")
        }
        if (!state.isConnected) {
            SimulatorReconnectingBanner(testTag = "build_reconnecting_banner")
        }

        val tabBodyContent: @Composable ColumnScope.() -> Unit = {
            if (selectedObject != null || multiSelectEnabled || state.effectiveSelectedIds.isNotEmpty()) {
                BuildStudioSelectionActionBarSection(
                    state = state,
                    onSelectTab = onSelectTab,
                    onLinkSelected = onLinkSelected,
                )
            }

            if (state.liveSelectedObject != null) {
                BuildStudioEditLinkedBarHost(
                    host = host,
                    session = host.session,
                    backend = state.backend,
                    liveSelectedObject = state.liveSelectedObject,
                    isConnected = state.isConnected,
                    rlvaAllowsEdit = state.rlvaAllowsEdit,
                    editLinkedEnabled = editLinkedEnabled,
                    onToggleEditLinked = onToggleEditLinked,
                    onSelectObject = onSelectObject,
                    onFocusCamera = onFocusCamera,
                    onStatus = state::setStatus,
                )
            }
            if (selectedObject != null && !state.rlvaAllowsEdit) BuildStudioRlvaEditBlockedBanner()

            BuildStudioActiveTabContent(
                state = state,
                initialFaceIndex = initialFaceIndex,
                multiSelectEnabled = multiSelectEnabled,
                onToggleMultiSelect = onToggleMultiSelect,
                onSelectObject = onSelectObject,
                onSelectTab = onSelectTab,
                onLinkSelected = onLinkSelected,
                onClearMultiSelect = onClearMultiSelect,
                onClose = handleClose,
                onCaptureViewportBitmap = onCaptureViewportBitmap,
                onStartFaceDropper = onStartFaceDropper,
                selectionModes = selectionModes,
                onUpdateArrayGhostPreview = onUpdateArrayGhostPreview,
                onUpdateSitTargetGhostPreview = onUpdateSitTargetGhostPreview,
                onUpdateParticlePreview = onUpdateParticlePreview,
                onUpdateSoundAudition = onUpdateSoundAudition,
                onUpdateSoundRadiusPreview = onUpdateSoundRadiusPreview,
                selectedReferenceLocalId = selectedReferenceLocalId,
                onSelectReferenceLocalId = onSelectReferenceLocalId,
            )
        }

        val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
        MovableTwoPaneLayout(
            primaryContent = { headerModifier ->
                Column(
                    modifier = headerModifier,
                    verticalArrangement = Arrangement.spacedBy(listSpacing),
                ) {
                    BuildStudioTabHeaderRow(
                        state = state,
                        onSelectTab = onSelectTab,
                    )
                    if (adaptiveSheetSpec.twoColumn) {
                        state.status?.let { currentStatus ->
                            BuildStudioStatusBanner(status = currentStatus)
                        }
                    }
                }
            },
            secondaryContent = { bodyModifier ->
                Column(
                    modifier = bodyModifier.testTag("build_studio_tab_body"),
                    verticalArrangement = Arrangement.spacedBy(listSpacing),
                    content = tabBodyContent,
                )
            },
            layoutKey = adaptiveSheetSpec.twoColumn,
        ) { headerPane, bodyPane ->
            if (adaptiveSheetSpec.twoColumn) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .testTag("build_studio_two_column"),
                    horizontalArrangement = Arrangement.spacedBy(listSpacing),
                ) {
                    headerPane(Modifier.weight(0.32f))
                    bodyPane(
                        Modifier
                            .weight(0.68f)
                            .verticalScroll(state.tabScrollState),
                    )
                }
            } else {
                headerPane(Modifier.fillMaxWidth())

                bodyPane(
                    Modifier
                        .fillMaxWidth()
                        .compactChromeAdaptiveVerticalScroll(columnScope = this, state = state.tabScrollState),
                )

                state.status?.let { currentStatus ->
                    BuildStudioStatusBanner(status = currentStatus)
                }
            }
        }
    }

    BuildStudioSheetChrome(
        state = state,
        includePanelChrome = includePanelChrome,
        embeddedInSheet = embeddedInSheet,
        requestClose = requestClose,
        modifier = modifier,
        panelBody = panelBody,
    )

    BuildStudioSheetModals(
        state = state,
        onClose = handleClose,
    )
}

@Composable
private fun BuildStudioTabHeaderRow(
    state: BuildStudioSheetState,
    onSelectTab: (BuildStudioTab) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("build_studio_tab_row"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        if (state.availableTabs.size > 1) {
            val entries =
                state.availableTabs.mapIndexed { idx, tab ->
                    val tabLabel =
                        when (tab) {
                            BuildStudioTab.CREATE -> stringResource(BuildStudioR.string.world_build_studio_tab_create)
                            BuildStudioTab.OBJECT -> stringResource(BuildStudioR.string.world_build_studio_tab_object)
                            BuildStudioTab.PERMISSIONS -> stringResource(BuildStudioR.string.world_build_studio_tab_perms)
                            BuildStudioTab.SHAPE -> stringResource(BuildStudioR.string.world_build_studio_tab_shape)
                            BuildStudioTab.TEXTURE -> viewerStringResource("world_build_studio_tab_texture", "Texture")
                            BuildStudioTab.CONTENTS -> viewerStringResource("world_build_studio_tab_contents", "Contents")
                            BuildStudioTab.FEATURES -> stringResource(BuildStudioR.string.world_build_studio_tab_features)
                            BuildStudioTab.PARTICLES -> stringResource(BuildStudioR.string.world_build_studio_tab_particles)
                            BuildStudioTab.SOUND -> stringResource(BuildStudioR.string.world_build_studio_tab_sound)
                            BuildStudioTab.ALIGN -> stringResource(BuildStudioR.string.world_build_studio_tab_align)
                            BuildStudioTab.ARRAY -> stringResource(BuildStudioR.string.world_build_studio_tab_array)
                            BuildStudioTab.SIT_TARGET -> stringResource(BuildStudioR.string.world_build_studio_tab_sit_target)
                        }
                    app.linkpoint.viewer.SubViewEntry(
                        id = tab.name.lowercase(),
                        label = tabLabel,
                        shortLabel = tabLabel.take(3).uppercase(),
                        code = "0${idx + 1}",
                    )
                }
            app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar(
                entries = entries,
                selectedId = state.activeTab.name.lowercase(),
                onSelect = { id ->
                    state.host.subViews.select(app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_BUILD, id)
                    state.availableTabs.firstOrNull { it.name.equals(id, ignoreCase = true) }?.let(onSelectTab)
                },
                modifier = Modifier.weight(1f),
                hideOnLcars = false,
                scrollable = true,
                testTagProvider = { entry -> "build_tab_${entry.id}" },
            )
        } else {
            Spacer(modifier = Modifier.weight(1f))
        }
        ThemedUndoRedoHeaderActions(
            canUndo = state.undoRedoUi.canUndo,
            canRedo = state.undoRedoUi.canRedo,
            onUndo = state::handleBuildUndo,
            onRedo = state::handleBuildRedo,
            undoTestTag = "build_studio_undo_button",
            redoTestTag = "build_studio_redo_button",
            undoContentDescription = state.undoRedoUi.undoContentDesc,
            redoContentDescription = state.undoRedoUi.redoContentDesc,
        )
    }
}

@Composable
private fun BuildStudioSelectionActionBarSection(
    state: BuildStudioSheetState,
    onSelectTab: (BuildStudioTab) -> Unit,
    onLinkSelected: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val selectedObject = state.selectedObject
    val summaryText =
        if (state.rootLocalId != null) {
            val count = state.effectiveSelectedIds.size.coerceAtLeast(1)
            viewerPluralStringResource(
                "world_build_studio_selection_summary",
                "%1\$d prim selected · #%2\$d",
                "%1\$d prims selected · Root #%2\$d",
                count,
                count,
                state.rootLocalId,
            )
        } else {
            stringResource(BuildStudioR.string.world_build_studio_multi_select)
        }
    val loadedCost =
        (state.objectCostController.state as? ResourceLoadState.Loaded)?.data
            ?: state.liveSelectedObject?.costData
    val landImpactLabel = stringResource(
        BuildStudioR.string.world_object_weights_land_impact_short,
        loadedCost?.landImpact?.toString() ?: "—",
    )
    ThemedSelectionActionBar(
        role = ThemedSurfaceRole.TILE,
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier.testTag("build_multiselect_bar"),
        summary = {
            Column(
                verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
            ) {
                Text(
                    text = summaryText,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (selectedObject != null) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = landImpactLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = cs.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("build_selection_land_impact"),
                        )
                        ThemedButton(
                            onClick = state.objectCostController::toggleDetails,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("build_weights_more_info"),
                        ) {
                            Text(
                                stringResource(
                                    if (state.objectCostController.showDetails) {
                                        ViewerResourceBridge.stringResByName("world_object_weights_less_info", "Hide Info")
                                    } else {
                                        ViewerResourceBridge.stringResByName("world_object_weights_more_info", "More Info")
                                    },
                                ),
                            )
                        }
                    }
                }
            }
        },
        actions = {
            if (state.canLink) {
                ThemedButton(
                    onClick = {
                        state.host.subViews.select(
                            app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_BUILD,
                            BuildStudioTab.ALIGN.name.lowercase(),
                        )
                        onSelectTab(BuildStudioTab.ALIGN)
                    },
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_bar_align"),
                ) {
                    Text(stringResource(BuildStudioR.string.world_build_studio_tab_align))
                }
            }
            ThemedButton(
                enabled = state.isConnected && state.canLink && state.rlvaAllowsEdit,
                onClick = {
                    if (state.backend.linkObjects(state.effectiveSelectedIds) { state.setStatus(it, isError = true) }) {
                        onLinkSelected()
                        state.setStatus(
                            state.resources.getQuantityString(
                                ViewerResourceBridge.pluralResByName("world_build_studio_linked_prims", "Linked %1\$d prim (root #%2\$d)", "Linked %1\$d prims (root #%2\$d)"),
                                state.effectiveSelectedIds.size,
                                state.effectiveSelectedIds.size,
                                state.rootLocalId ?: 0L,
                            ),
                        )
                    }
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_bar_link"),
            ) {
                Text(stringResource(BuildStudioR.string.world_build_studio_link))
            }
            ThemedButton(
                enabled = state.isConnected && selectedObject != null && state.rlvaAllowsEdit,
                onClick = {
                    val ids =
                        if (state.effectiveSelectedIds.isNotEmpty()) {
                            state.effectiveSelectedIds
                        } else {
                            listOfNotNull(selectedObject?.localId)
                        }
                    if (ids.isNotEmpty()) {
                        if (state.backend.delinkObjects(ids) { state.setStatus(it, isError = true) }) {
                            state.setStatus(state.resources.getString(BuildStudioR.string.world_build_studio_status_delink_requested))
                        }
                    }
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_bar_delink"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(stringResource(BuildStudioR.string.world_build_studio_delink))
            }
            if (selectedObject != null) {
                ThemedButton(
                    enabled = state.isConnected,
                    onClick = { state.showBackupObjectDialog = true },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_bar_backup_object"),
                    playInteractionSound = false,
                ) {
                    Text(viewerStringResource("world_action_backup_object_chip", "Export Object"))
                }
            }
        },
    )
    if (selectedObject != null && state.objectCostController.showDetails) {
        ObjectWeightsBreakdownCard(
            state = state.objectCostController.state,
            onRefresh = state.objectCostController.refresh,
            cardTestTag = "build_weights_breakdown_card",
            refreshTestTag = "build_weights_refresh",
        )
    }
}

@Composable
private fun BuildStudioActiveTabContent(
    state: BuildStudioSheetState,
    initialFaceIndex: Int,
    multiSelectEnabled: Boolean,
    onToggleMultiSelect: (Boolean) -> Unit,
    onSelectObject: (SimObject) -> Unit,
    onSelectTab: (BuildStudioTab) -> Unit,
    onLinkSelected: () -> Unit,
    onClearMultiSelect: () -> Unit,
    onClose: () -> Unit,
    onCaptureViewportBitmap: (suspend () -> Bitmap?)?,
    onStartFaceDropper: (() -> Unit)?,
    selectionModes: BuildStudioSelectionModes,
    onUpdateArrayGhostPreview: (app.linkpoint.core.scene.ProceduralArrayGhostPreview?) -> Unit,
    onUpdateSitTargetGhostPreview: (app.linkpoint.core.scene.SitTargetGhostPreview?) -> Unit = {},
    onUpdateParticlePreview: (ParticlePreviewOverride?) -> Unit = {},
    onUpdateSoundAudition: (LocalSoundAudition?) -> Unit = {},
    onUpdateSoundRadiusPreview: (SoundRadiusPreviewOverride?) -> Unit = {},
    selectedReferenceLocalId: Long? = null,
    onSelectReferenceLocalId: ((Long) -> Unit)? = null,
) {
    val host = state.host
    val session = host.session
    val selectedObject = state.selectedObject
    val foliageSelection = remember { FoliageRezzerSelectionState() }
    val rezPlatformSizeMeters by host.rezPlatformSizeMeters.collectAsStateWithLifecycle()
    when (state.activeTab) {
        BuildStudioTab.CREATE -> {
            BuildStudioCreateTabHost(
                backend = state.backend,
                selectedObject = selectedObject,
                rlvaAllowsRez = state.rlvaAllowsRez,
                rlvaAllowsEdit = state.rlvaAllowsEdit,
                multiSelectEnabled = multiSelectEnabled,
                canLink = state.canLink,
                effectiveSelectedIds = state.effectiveSelectedIds,
                rootLocalId = state.rootLocalId,
                onToggleMultiSelect = onToggleMultiSelect,
                onClearMultiSelect = onClearMultiSelect,
                onLinkSelected = onLinkSelected,
                onRequestDelete = { state.showDeleteConfirm = true },
                onOpenRezStudioPlan = { state.showRezStudioPlanWizard = true },
                onOpenImportOxp = { state.showOxpImportWizard = true },
                onOpenFloorplanEditor = { state.showFloorplanEditor = true },
                gridSettings = state.gridSettings,
                onUpdateGridSettings = host::updateBuildGridSettings,
                defaultCreationPermissions = state.defaultCreationPermissions,
                onUpdateDefaultCreationPermissions = host::updateDefaultCreationPermissions,
                foliageSelection = foliageSelection,
                selectionModes = selectionModes,
                rezPlatformSizeMeters = rezPlatformSizeMeters,
                sectionState = state.sectionState,
                onStatus = state::setStatus,
            )
        }

        BuildStudioTab.OBJECT -> {
            if (selectedObject != null) {
                BuildStudioObjectTabHost(
                    session = session,
                    backend = state.backend,
                    selectedObject = selectedObject,
                    liveSelectedObject = state.liveSelectedObject,
                    effectiveSelectedIds = state.effectiveSelectedIds,
                    inspectInfo = state.inspectInfo,
                    gridSettings = state.gridSettings,
                    posSizeDecimals = state.posSizeDecimals,
                    rotDecimals = state.rotDecimals,
                    isChildPrim = state.isChildPrim,
                    isObjectLocked = state.isObjectLocked,
                    transformFields = state.transformFields,
                    extendedFields = state.extendedFields,
                    onSelectTab = onSelectTab,
                    onRecordEditTransition = state::recordEditTransition,
                    onStatus = state::setStatus,
                    host = host,
                    rlvaAllowsEdit = state.rlvaAllowsEdit,
                    onBufferedMetadataDirtyChange = { state.hasBufferedObjectMetadataEdits = it },
                    selectedReferenceLocalId = selectedReferenceLocalId,
                    onSelectReferenceLocalId = onSelectReferenceLocalId,
                    sectionState = state.sectionState,
                )
            }
        }

        BuildStudioTab.PERMISSIONS -> {
            if (selectedObject != null) {
                BuildStudioPermissionsTabHost(
                    session = session,
                    backend = state.backend,
                    selectedObject = selectedObject,
                    inspectInfo = state.inspectInfo,
                    isConnected = state.isConnected && state.rlvaAllowsEdit,
                    onOpenGroupPicker = { state.showGroupPickerState.value = true },
                    onOpenDeedConfirm = { state.showDeedConfirmState.value = true },
                    onOpenBulkContentPermissions = { state.showBulkContentPermissions = true },
                    sectionState = state.sectionState,
                    onStatus = state::setStatus,
                )
            }
        }

        BuildStudioTab.SHAPE -> {
            if (selectedObject != null) {
                BuildStudioShapeTabHost(
                    backend = state.backend,
                    selectedObject = state.liveSelectedObject ?: selectedObject,
                    shapeParams = state.shapeParams,
                    onShapeParamsChange = { state.shapeParams = it },
                    sculptInfo = state.shapeSculpt,
                    onSculptInfoChange = { state.shapeSculpt = it },
                    shapeClipboard = state.shapeClipboard,
                    onShapeClipboardChange = { host.buildShapeClipboard.value = it },
                    canModifyObject = state.canModifyObject,
                    readOnlyMsg = state.readOnlyObjectMsg,
                    assetDisplayNameCache = state.assetDisplayNameCache,
                    historyRevision = state.historyRevision,
                    onOpenAssetPicker = { assetType, title, onPicked ->
                        state.activeAssetPicker = AssetPickerRequest(assetType, title, onPicked)
                    },
                    onRecordShapeEdit = { nextParams, nextSculpt ->
                        state.recordEditTransition(BuildEditKind.SHAPE) { base ->
                            base.copy(params = nextParams, sculpt = nextSculpt)
                        }
                    },
                    sectionState = state.sectionState,
                    onStatus = state::setStatus,
                    host = host,
                )
            }
        }

        BuildStudioTab.TEXTURE -> if (selectedObject != null) {
            BuildStudioTextureTabHost(
                session = session,
                backend = state.backend,
                swatchSession = host.liveBuildStudioSwatches(),
                selectedObject = selectedObject,
                effectiveSelectedIds = state.effectiveSelectedIds,
                isTextureTabActive = state.activeTab == BuildStudioTab.TEXTURE,
                initialFaceIndex = initialFaceIndex,
                extendedFields = state.extendedFields,
                historyRevision = state.historyRevision,
                copiedFace = state.copiedFace,
                onCopiedFaceChange = { state.copiedFace = it },
                assetDisplayNameCache = state.assetDisplayNameCache,
                canModifyObject = state.canModifyObject,
                readOnlyMsg = state.readOnlyObjectMsg,
                onOpenAssetPicker = { assetType, title, onPicked ->
                    state.activeAssetPicker = AssetPickerRequest(assetType, title, onPicked)
                },
                onRecordTextureEdit = { prevTex, nextTex ->
                    state.recordEditTransition(
                        kind = BuildEditKind.TEXTURE,
                        beforeTransform = { it.copy(texture = prevTex) },
                        afterTransform = { it.copy(texture = nextTex) },
                    )
                },
                onRecordLegacyMaterialEdit = { prevTex, nextTex, prevMat, nextMat ->
                    state.recordEditTransition(
                        kind = BuildEditKind.LEGACY_MATERIAL,
                        beforeTransform = { it.copy(texture = prevTex, legacyMaterial = prevMat) },
                        afterTransform = { it.copy(texture = nextTex, legacyMaterial = nextMat) },
                    )
                },
                onRecordPbrMaterialEdit = { prevTex, nextTex, prevLegacy, nextLegacy, prevPbr, nextPbr ->
                    state.recordEditTransition(
                        kind = BuildEditKind.PBR_MATERIAL,
                        beforeTransform = {
                            it.copy(
                                texture = prevTex,
                                legacyMaterial = prevLegacy,
                                pbrMaterial = prevPbr,
                            )
                        },
                        afterTransform = {
                            it.copy(
                                texture = nextTex,
                                legacyMaterial = nextLegacy,
                                pbrMaterial = nextPbr,
                            )
                        },
                    )
                },
                onStartFaceDropper = onStartFaceDropper,
                onStatus = { msg, isError -> state.setStatus(msg, isError) },
                onClose = onClose,
                materialEnv = rememberLiveBuildMaterialEnvironment(host),
                colorSampler = rememberBuildStudioColorSamplerState(
                    onCaptureViewportBitmap = onCaptureViewportBitmap,
                    onStatus = { msg, isError -> state.setStatus(msg, isError) },
                    host = host,
                ),
                sectionState = state.sectionState,
            )
        }

        BuildStudioTab.FEATURES -> {
            if (selectedObject != null) {
                val baseObj = state.liveSelectedObject ?: selectedObject
                val currentFeatures = state.extendedFields.featuresSnapshot
                val effectiveFeaturesObject = remember(baseObj, currentFeatures) {
                    baseObj.copy(
                        light = currentFeatures.light,
                        lightImage = currentFeatures.lightImage,
                        hasFlexible = currentFeatures.flexible != null,
                        flexible = currentFeatures.flexible,
                        physicsData = currentFeatures.physicsData,
                    )
                }
                BuildStudioFeaturesTabHost(
                    session = session,
                    backend = state.backend,
                    selectedObject = effectiveFeaturesObject,
                    inspectInfo = state.inspectInfo,
                    assetDisplayNameCache = state.assetDisplayNameCache,
                    rlvaAllowsEdit = state.rlvaAllowsEdit,
                    onOpenAssetPicker = { assetType, title, onPicked ->
                        state.activeAssetPicker = AssetPickerRequest(assetType, title, onPicked)
                    },
                    onStatus = { msg, isError -> state.setStatus(msg, isError) },
                    host = host,
                    onRecordFeatureEdit = { beforeFeatures, afterFeatures ->
                        state.extendedFields.featuresSnapshot = afterFeatures
                        state.recordEditTransition(
                            kind = BuildEditKind.FEATURES,
                            beforeTransform = { it.copy(features = beforeFeatures) },
                            afterTransform = { it.copy(features = afterFeatures) },
                        )
                    },
                    colorSampler = rememberBuildStudioColorSamplerState(
                        onCaptureViewportBitmap = onCaptureViewportBitmap,
                        onStatus = { msg, isError -> state.setStatus(msg, isError) },
                        host = host,
                    ),
                    sectionState = state.sectionState,
                )
            }
        }

        BuildStudioTab.PARTICLES -> {
            if (selectedObject != null) {
                BuildStudioParticlesTabHost(
                    backend = state.backend,
                    selectedObject = state.liveSelectedObject ?: selectedObject,
                    inspectInfo = state.inspectInfo,
                    assetDisplayNameCache = state.assetDisplayNameCache,
                    rlvaAllowsEdit = state.rlvaAllowsEdit,
                    onOpenAssetPicker = { assetType, title, onPicked ->
                        state.activeAssetPicker = AssetPickerRequest(assetType, title) { assetId, _ ->
                            onPicked(assetId)
                        }
                    },
                    onUpdateParticlePreview = onUpdateParticlePreview,
                    onStatus = { msg, isError -> state.setStatus(msg, isError) },
                    host = host,
                    colorSampler = rememberBuildStudioColorSamplerState(
                        onCaptureViewportBitmap = onCaptureViewportBitmap,
                        onStatus = { msg, isError -> state.setStatus(msg, isError) },
                        host = host,
                    ),
                )
            }
        }

        BuildStudioTab.SOUND -> {
            if (selectedObject != null) {
                BuildStudioSoundTabHost(
                    backend = state.backend,
                    selectedObject = state.liveSelectedObject ?: selectedObject,
                    inspectInfo = state.inspectInfo,
                    assetDisplayNameCache = state.assetDisplayNameCache,
                    rlvaAllowsEdit = state.rlvaAllowsEdit,
                    onOpenAssetPicker = { assetType, title, onPicked ->
                        state.activeAssetPicker = AssetPickerRequest(assetType, title) { assetId, _ ->
                            onPicked(assetId)
                        }
                    },
                    onUpdateSoundAudition = onUpdateSoundAudition,
                    onUpdateSoundRadiusPreview = onUpdateSoundRadiusPreview,
                    onStatus = { msg, isError -> state.setStatus(msg, isError) },
                    host = host,
                )
            }
        }

        BuildStudioTab.CONTENTS -> {
            if (selectedObject != null) {
                BuildStudioContentsTabHost(
                    host = host,
                    backend = state.backend,
                    selectedObject = selectedObject,
                    inspectInfo = state.inspectInfo,
                    isConnected = state.isConnected,
                    rlvaAllowsEdit = state.rlvaAllowsEdit,
                    rlvaAllowsViewNote = state.rlvaAllowsViewNote,
                    rlvaAllowsViewScript = state.rlvaAllowsViewScript,
                    copyingContents = state.copyingContents,
                    copyWearFeedback = state.copyWearFeedback,
                    onClearCopyWearError = { state.localCopyWearError = null },
                    onCopyWearError = { state.localCopyWearError = it },
                    onShowAddItemDialog = { state.showAddItemDialog = true },
                    onEditScript = {
                        if (!state.rlvaAllowsViewScript) {
                            state.setStatus(
                                state.resources.getString(
                                    ViewerResourceBridge.stringResByName(
                                        "core_notice_rlva_viewscript_restricted",
                                        "Viewing or editing scripts is blocked by RLVa restrictions.",
                                    ),
                                ),
                                isError = true,
                            )
                        } else {
                            state.editingScriptId = it.itemId.toString()
                        }
                    },
                    onViewNotecard = {
                        if (!state.rlvaAllowsViewNote) {
                            state.setStatus(
                                state.resources.getString(
                                    ViewerResourceBridge.stringResByName(
                                        "core_notice_rlva_viewnote_restricted",
                                        "Viewing or editing notecards is blocked by RLVa restrictions.",
                                    ),
                                ),
                                isError = true,
                            )
                        } else {
                            state.readingNotecard = it
                        }
                    },
                    onRequestDeleteItem = { state.pendingDeleteItem = it },
                    onOpenBulkContentPermissions = { state.showBulkContentPermissions = true },
                    sectionState = state.sectionState,
                    onStatus = { msg, isError -> state.setStatus(msg, isError) },
                )
            }
        }

        BuildStudioTab.ALIGN -> {
            BuildStudioAlignTabHost(
                session = session,
                effectiveSelectedIds = state.effectiveSelectedIds,
                rootLocalId = state.rootLocalId,
                isConnected = state.isConnected && state.rlvaAllowsEdit,
                sectionState = state.sectionState,
                onExecuteAlign = { mode, axis, edge, anchorToRoot ->
                    executeBuildStudioAlign(
                        backend = state.backend,
                        resources = state.resources,
                        effectiveSelectedIds = state.effectiveSelectedIds,
                        mode = mode,
                        axis = axis,
                        edge = edge,
                        anchorToRoot = anchorToRoot,
                        batchPositionHistory = state.batchPositionHistory,
                        onReject = { state.performHaptic(HapticEffect.REJECT) },
                        onStatus = { msg, isError -> state.setStatus(msg, isError = isError) },
                        onBatchApplied = { afterMap ->
                            state.batchHistoryRevision += 1
                            state.lastEditWasBatch = true
                            state.syncPositionFieldsIfSelected(afterMap)
                        },
                    )
                },
            )
        }

        BuildStudioTab.ARRAY -> BuildStudioArrayTabHost(
            session = session,
            backend = state.backend,
            selectedObject = state.liveSelectedObject,
            isConnected = state.isConnected,
            rlvaAllowsRez = state.rlvaAllowsRez,
            sourceObjectModifiable = !state.isObjectLocked && state.canModifyObject,
            batchCreationHistory = state.batchCreationHistory,
            onBatchCreated = { state.batchCreationRevision += 1 },
            onSelectObject = onSelectObject,
            onUpdateArrayGhostPreview = onUpdateArrayGhostPreview,
            onStatus = { m, e -> state.setStatus(m, isError = e) },
        )

        BuildStudioTab.SIT_TARGET -> if (selectedObject != null) {
            val propsMap by session.objectProperties.collectAsStateWithLifecycle()
            BuildStudioSitTargetTabHost(
                session = session,
                backend = state.backend,
                selectedObject = state.liveSelectedObject ?: selectedObject,
                propsMap = propsMap,
                isConnected = state.isConnected,
                canModify = !state.isObjectLocked && state.canMutateContents,
                onUpdateSitTargetGhostPreview = onUpdateSitTargetGhostPreview,
                onStatus = { m, e -> state.setStatus(m, isError = e) },
                host = host,
            )
        }
    }
}

@Composable
private fun BuildStudioSheetChrome(
    state: BuildStudioSheetState,
    includePanelChrome: Boolean,
    embeddedInSheet: Boolean,
    requestClose: () -> Unit,
    modifier: Modifier,
    panelBody: @Composable ColumnScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val selectedObject = state.selectedObject
    val liveSelectedObject = state.liveSelectedObject
    if (includePanelChrome) {
        ThemedToolPanel(
            title =
            if (selectedObject == null) {
                stringResource(BuildStudioR.string.world_build_studio_title)
            } else {
                state.inspectInfo?.name?.ifBlank { null }
                    ?: viewerStringResource("world_build_studio_prim_number", "Prim #%1\$d", selectedObject.localId)
            },
            subtitle =
            if (liveSelectedObject == null) {
                stringResource(BuildStudioR.string.world_build_studio_create_rez_subtitle)
            } else {
                val formattedX = LocaleFormatters.formatDecimal(liveSelectedObject.position.x, decimals = 1)
                val formattedY = LocaleFormatters.formatDecimal(liveSelectedObject.position.y, decimals = 1)
                val formattedZ = LocaleFormatters.formatDecimal(liveSelectedObject.position.z, decimals = 1)
                if (state.isChildPrim) {
                    stringResource(
                        BuildStudioR.string.world_build_studio_local_offset_subtitle,
                        formattedX,
                        formattedY,
                        formattedZ,
                    )
                } else {
                    stringResource(
                        BuildStudioR.string.world_build_studio_region_pos_subtitle,
                        formattedX,
                        formattedY,
                        formattedZ,
                    )
                }
            },
            accentColor = cs.primary,
            onClose = requestClose,
            showBody = !state.collapsed,
            headerActions = {
                ThemedChip(
                    selected = state.showSelectionBeam,
                    onClick = {
                        state.host.setShowSelectionBeam(!state.showSelectionBeam)
                        state.performHaptic(HapticEffect.SELECTION_TICK)
                    },
                    label = {
                        Text(
                            text = if (state.showSelectionBeam) {
                                stringResource(BuildStudioR.string.world_build_studio_beam_on)
                            } else {
                                stringResource(BuildStudioR.string.world_build_studio_beam_off)
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.World.TeleportZap,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_studio_beam_toggle"),
                )
                if (state.hasUnsavedEdits) {
                    StudioUnsavedEditsBadge(testTag = "build_studio_unsaved_indicator")
                }
                ThemedToolPanelCollapseButton(
                    collapsed = state.collapsed,
                    onToggle = state.toggleCollapsed,
                    testTag = "build_studio_collapse_toggle",
                )
            },
            scrollableBody = false,
            compactBodyHeaderReserve = 180.dp,
            embeddedInSheet = embeddedInSheet,
            applyReadingMeasure = false,
            stargateChevronIndex = state.activeTab.ordinal,
            modifier = modifier.testTag("build_studio_sheet"),
            content = panelBody,
        )
    } else {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .testTag("build_studio_sheet"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            content = panelBody,
        )
    }
}

@Composable
private fun BuildStudioSheetModals(
    state: BuildStudioSheetState,
    onClose: () -> Unit,
) {
    val host = state.host
    val session = host.session
    val selectedObject = state.selectedObject
    val objId = state.objId

    if (state.showDeleteConfirm && selectedObject != null) {
        val objectLabel = state.inspectInfo?.name?.takeIf { it.isNotBlank() }
            ?: viewerStringResource("world_object_fallback_name", "Object #%1\$d", selectedObject.localId)
        ConfirmDestructiveDialog(
            title = stringResource(
                if (state.isObjectLocked) {
                    BuildStudioR.string.world_confirm_delete_locked_object_title
                } else {
                    ViewerResourceBridge.stringResByName("world_confirm_delete_object_title", "Delete In-World Object?")
                },
            ),
            message = stringResource(
                if (state.isObjectLocked) {
                    BuildStudioR.string.world_confirm_delete_locked_object_message
                } else {
                    ViewerResourceBridge.stringResByName("world_confirm_delete_object_message", "Deletes \"%1\$s\" from the region and sends it to Trash if you have permission. This action runs on the simulator.")
                },
                objectLabel,
            ),
            confirmLabel = viewerStringResource("world_confirm_delete_action", "Delete"),
            onConfirm = {
                state.showDeleteConfirm = false
                if (state.backend.deleteObject(selectedObject.localId) { state.setStatus(it, isError = true) }) {
                    onClose()
                }
            },
            onDismiss = { state.showDeleteConfirm = false },
            confirmTestTag = "build_delete_confirm",
        )
    }

    if (state.showDiscardConfirm) {
        ConfirmDestructiveDialog(
            title = viewerStringResource("world_studio_discard_edits_title", "Discard unsaved edits?"),
            message = stringResource(BuildStudioR.string.world_build_studio_discard_body),
            confirmLabel = viewerStringResource("world_lsl_script_editor_discard_confirm", "Discard"),
            dismissLabel = viewerStringResource("world_lsl_script_editor_discard_keep", "Keep editing"),
            onConfirm = {
                state.showDiscardConfirm = false
                onClose()
            },
            onDismiss = { state.showDiscardConfirm = false },
            confirmTestTag = "build_studio_discard_confirm",
            dismissTestTag = "build_studio_discard_cancel",
        )
    }

    if (state.showFloorplanEditor) {
        val connectionState by session.state.collectAsStateWithLifecycle()
        val parcel by session.parcel.collectAsStateWithLifecycle()
        val activeGroupId by session.activeGroupId.collectAsStateWithLifecycle()
        val groups by session.groups.collectAsStateWithLifecycle()
        val agentPos by session.agentPosition.collectAsStateWithLifecycle()
        FloorplanEditorDialog(
            mode = FloorplanEditorMode.LIVE,
            gridSettings = state.gridSettings,
            onDismiss = { state.showFloorplanEditor = false },
            onStatus = state::setStatus,
            connectionState = connectionState,
            parcel = parcel,
            selfId = session.selfId,
            activeGroupId = activeGroupId,
            groups = groups,
            rlvaAllowsRez = state.rlvaAllowsRez,
            rlvaAllowsEdit = state.rlvaAllowsEdit,
            anchorAvailable = agentPos != null,
            onRezProject = { compiledProject ->
                state.pendingRezStudioPlanProject = compiledProject
                state.showFloorplanEditor = false
                state.showRezStudioPlanWizard = true
            },
        )
    }

    if (state.showRezStudioPlanWizard) {
        RezStudioPlanWizardDialog(
            session = session,
            rlvaAllowsRez = state.rlvaAllowsRez,
            onDismiss = {
                state.showRezStudioPlanWizard = false
                state.pendingRezStudioPlanProject = null
            },
            onStatus = state::setStatus,
            initialProject = state.pendingRezStudioPlanProject,
            manifestStore = host.studioBuildSyncManifestStore,
            accountScope = host.activeAccountKey(),
            outboxStore = host.offlineOutboxStore,
            onQueueOfflineBuild = { project, writeArchive, uploadAssets, approvedFee, conflictResolution, manifestProvenanceToken, allowInPlaceUpdates ->
                val region = session.region.value
                val parcelName = session.parcel.value?.name
                host.queueOfflineStudioBuildSync(
                    projectId = project.manifest.projectId,
                    projectName = project.manifest.projectName.ifBlank { project.regionName },
                    targetRegionName = region?.name,
                    targetRegionHandle = region?.handle,
                    targetParcelName = parcelName,
                    uploadBundledAssets = uploadAssets,
                    approvedUploadFeeLinden = approvedFee,
                    conflictResolution = conflictResolution,
                    manifestProvenanceToken = manifestProvenanceToken,
                    allowInPlaceUpdates = allowInPlaceUpdates,
                    writeArchive = writeArchive,
                )
            },
            deviceTierDefaults = host.prefs.deviceTierDefaults,
            oxpBackupTrimEvent = host.oxpBackupTrimEvent,
            materialFetcher = host.materials,
        )
    }

    if (state.showOxpImportWizard) {
        OxpImportWizardDialog(
            session = session,
            rlvaAllowsRez = state.rlvaAllowsRez,
            onDismiss = { state.showOxpImportWizard = false },
            onStatus = state::setStatus,
            deviceTierDefaults = host.prefs.deviceTierDefaults,
            trimMemoryEvent = host.oxpBackupTrimEvent,
        )
    }

    val backupTarget = selectedObject
    if (state.showBackupObjectDialog && backupTarget != null) {
        ObjectBackupExportDialog(
            session = session,
            targetLocalId = backupTarget.localId,
            fallbackName = state.inspectInfo?.name?.takeIf { it.isNotBlank() } ?: "#${backupTarget.localId}",
            onDismiss = { state.showBackupObjectDialog = false },
            onStatus = state::setStatus,
            deviceTierDefaults = host.prefs.deviceTierDefaults,
            legacyMaterialFetcher = host.legacyMaterials,
        )
    }

    if (selectedObject != null && (state.showGroupPickerState.value || state.showDeedConfirmState.value)) {
        BuildStudioGroupDeedDialogsHost(
            session = session,
            backend = state.backend,
            selectedObject = selectedObject,
            inspectInfo = state.inspectInfo,
            showGroupPickerState = state.showGroupPickerState,
            showDeedConfirmState = state.showDeedConfirmState,
            onStatus = state::setStatus,
        )
    }

    val pickerReq = state.activeAssetPicker
    if (pickerReq != null) {
        FeatureBuildStudioHostBridge.modals.InventoryAssetPicker(
            host = host,
            assetType = pickerReq.assetType,
            title = pickerReq.title,
            onSelect = pickerReq.onPicked,
            onDismiss = { state.activeAssetPicker = null },
        )
    }

    val deleteTarget = state.pendingDeleteItem
    if (deleteTarget != null && selectedObject != null && objId != null) {
        ThemedDialog(
            title = stringResource(BuildStudioR.string.world_build_studio_remove_from_object_title),
            onDismissRequest = { state.pendingDeleteItem = null },
            dismissButton = {
                ThemedButton(
                    onClick = { state.pendingDeleteItem = null },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(viewerStringResource("world_build_studio_close", "Close"))
                }
            },
            confirmButton = {
                ThemedButton(
                    enabled = state.canMutateContents,
                    onClick = {
                        if (!state.canModifyObject) {
                            state.setStatus(state.readOnlyObjectMsg, isError = true)
                        } else {
                            if (state.backend.removeTaskInventoryItem(selectedObject.localId, objId, deleteTarget.itemId) {
                                    state.setStatus(it, isError = true)
                                }
                            ) {
                                state.setStatus(state.resources.getString(BuildStudioR.string.world_build_studio_status_removed_item, deleteTarget.name))
                            }
                        }
                        state.pendingDeleteItem = null
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("contents_delete_confirm"),
                ) {
                    Text(viewerStringResource("shell_more_remove", "Remove"))
                }
            },
        ) {
            Text(stringResource(BuildStudioR.string.world_build_studio_remove_from_object_body, deleteTarget.name))
        }
    }

    val openScript = state.editingScript
    if (openScript != null && objId != null) {
        FeatureBuildStudioHostBridge.modals.LslScriptEditor(
            host = host,
            objectId = objId,
            scriptItem = openScript,
            canModify = ObjectPermissionsLogic.canModifyTaskItem(
                inspectInfo = state.inspectInfo,
                item = openScript,
                agentId = session.selfId,
                activeGroupId = state.activeGroupId,
            ),
            canControlScript = ObjectPermissionsLogic.canControlTaskScripts(
                inspectInfo = state.inspectInfo,
                agentId = session.selfId,
                activeGroupId = state.activeGroupId,
            ),
            onDismiss = { state.editingScriptId = null },
        )
    }

    val openNotecard = state.readingNotecard
    if (openNotecard != null && state.editingNotecard == null && objId != null) {
        val canEditOpenNotecard = canEditLiveTaskNotecard(
            isConnected = state.isConnected,
            hasUpdateNotecardTaskCap = state.hasUpdateNotecardTaskCap,
            rlvaAllowsViewNote = state.rlvaAllowsViewNote,
            rlvaAllowsEdit = state.rlvaAllowsEdit,
            inspectInfo = state.inspectInfo,
            item = openNotecard,
            agentId = session.selfId,
            activeGroupId = state.activeGroupId,
        )
        FeatureBuildStudioHostBridge.modals.NotecardReader(
            notecardKey = Triple(objId, openNotecard.itemId, state.notecardReloadNonce),
            title = openNotecard.name,
            loading = state.notecardLoading,
            error = state.notecardError,
            body = state.notecardBody,
            embeddedItems = state.notecardEmbeddedItems,
            canEdit = canEditOpenNotecard,
            onDismiss = { state.readingNotecard = null },
            onRetryLoad = { state.notecardReloadNonce++ },
            onEdit = {
                if (!canEditOpenNotecard) return@NotecardReader
                val currentBody = state.notecardBody ?: return@NotecardReader
                state.editingNotecardInitialBody = currentBody
                state.editingNotecardEmbeddedItemsBlock = state.notecardEmbeddedItemsBlock
                state.editingNotecardEmbeddedItemCount = state.notecardEmbeddedItemCount
                state.editingNotecardEmbeddedItems = state.notecardEmbeddedItems
                state.editingNotecard = openNotecard
            },
            onTeleportSlurl = { dest ->
                state.readingNotecard = null
                host.pendingTeleportPrompt.value = dest
            },
            onCopyItem = { embeddedItem ->
                val _ = session.copyInventoryFromNotecardAsync(
                    notecardItemId = openNotecard.itemId,
                    embeddedItem = embeddedItem,
                    objectId = objId,
                )
            },
            host = host,
        )
    }

    val activeEditingNotecard = state.editingNotecard
    if (activeEditingNotecard != null && objId != null) {
        FeatureBuildStudioHostBridge.modals.NotecardEditor(
            host = host,
            taskId = objId,
            notecardItem = activeEditingNotecard,
            initialText = state.editingNotecardInitialBody,
            embeddedItemsBlock = state.editingNotecardEmbeddedItemsBlock,
            embeddedItemCount = state.editingNotecardEmbeddedItemCount,
            embeddedItems = state.editingNotecardEmbeddedItems,
            onSaved = { updatedBody ->
                state.notecardBody = updatedBody
                val refreshedItem = session.taskInventories.value[objId]
                    ?.firstOrNull { it.itemId == activeEditingNotecard.itemId }
                if (refreshedItem != null) {
                    state.readingNotecard = refreshedItem
                }
                state.editingNotecard = null
            },
            onDismiss = { state.editingNotecard = null },
        )
    }

    if (state.showAddItemDialog && selectedObject != null) {
        BuildStudioAddItemDialogHost(
            host = host,
            backend = state.backend,
            selectedObject = selectedObject,
            inspectInfo = state.inspectInfo,
            canMutateContents = state.canMutateContents,
            canModifyObject = state.canModifyObject,
            readOnlyObjectMsg = state.readOnlyObjectMsg,
            onDismiss = { state.showAddItemDialog = false },
            onRequestNoCopyMove = { invItem ->
                state.pendingNoCopyAddItem = invItem
                state.showAddItemDialog = false
            },
            onStatus = state::setStatus,
        )
    }

    val noCopyTarget = state.pendingNoCopyAddItem
    if (noCopyTarget != null && selectedObject != null) {
        ThemedDialog(
            title = stringResource(BuildStudioR.string.world_build_studio_move_no_copy_title),
            onDismissRequest = { state.pendingNoCopyAddItem = null },
            dismissButton = {
                ThemedButton(
                    onClick = { state.pendingNoCopyAddItem = null },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(viewerStringResource("world_build_studio_close", "Close"))
                }
            },
            confirmButton = {
                ThemedButton(
                    enabled = state.canMutateContents,
                    onClick = {
                        if (!state.canModifyObject) {
                            state.setStatus(state.readOnlyObjectMsg, isError = true)
                        } else {
                            if (state.backend.copyInventoryToTask(selectedObject.localId, noCopyTarget) {
                                    state.setStatus(it, isError = true)
                                }
                            ) {
                                state.setStatus(state.resources.getString(BuildStudioR.string.world_build_studio_status_moved_item, noCopyTarget.name))
                            }
                        }
                        state.pendingNoCopyAddItem = null
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("contents_move_no_copy_confirm"),
                ) {
                    Text(stringResource(BuildStudioR.string.world_build_studio_move_no_copy_confirm))
                }
            },
        ) {
            Text(stringResource(BuildStudioR.string.world_build_studio_move_no_copy_body, noCopyTarget.name))
        }
    }
    if (state.showBulkContentPermissions && selectedObject != null) {
        BuildStudioScopedBulkContentPermissionsHost(
            session = session,
            backend = state.backend,
            selectedObject = selectedObject,
            liveSelectedObject = state.liveSelectedObject,
            inspectInfo = state.inspectInfo,
            canMutate = state.canMutateContents && state.backend.isLiveSession,
            readOnlyMessage = if (!state.isConnected) viewerStringResource("shell_reconnecting_action_unavailable", "Reconnecting to simulator. Please wait until connected.") else state.readOnlyObjectMsg,
            onDismiss = { state.showBulkContentPermissions = false },
            onStatus = state::setStatus,
        )
    }
}

internal fun canEditLiveTaskNotecard(
    isConnected: Boolean,
    hasUpdateNotecardTaskCap: Boolean,
    rlvaAllowsViewNote: Boolean,
    rlvaAllowsEdit: Boolean,
    inspectInfo: ObjectInspectInfo?,
    item: TaskInventoryItem,
    agentId: UUID?,
    activeGroupId: UUID?,
): Boolean = isConnected &&
    hasUpdateNotecardTaskCap &&
    rlvaAllowsViewNote &&
    rlvaAllowsEdit &&
    ObjectPermissionsLogic.canModifyTaskItem(
        inspectInfo = inspectInfo,
        item = item,
        agentId = agentId,
        activeGroupId = activeGroupId,
    )
