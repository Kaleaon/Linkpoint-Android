package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.FloorplanCompilationResult
import app.linkpoint.core.scene.FloorplanCompiler
import app.linkpoint.core.scene.FloorplanDocument
import app.linkpoint.core.scene.FloorplanEditorHistory
import app.linkpoint.core.scene.FloorplanEditorHistorySnapshot
import app.linkpoint.core.scene.FloorplanEditorTool
import app.linkpoint.core.scene.FloorplanGeometryUtils
import app.linkpoint.core.scene.FloorplanLinkMode
import app.linkpoint.core.scene.FloorplanOpening
import app.linkpoint.core.scene.FloorplanOpeningKind
import app.linkpoint.core.scene.FloorplanPoint
import app.linkpoint.core.scene.FloorplanSlabOptions
import app.linkpoint.core.scene.FloorplanWallSegment
import app.linkpoint.core.scene.LinksetRules
import app.linkpoint.core.scene.StudioPlanPreflightBlocker
import app.linkpoint.core.scene.StudioPlanPreflightResult
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.viewer.data.SafPendingActionStore
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.ConfirmDiscardChangesDialog
import app.linkpoint.viewer.ui.components.LocalAdaptiveDialogSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableTwoPaneContainer
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.UUID

/** Target environment for [FloorplanEditorDialog]. */
enum class FloorplanEditorMode {
    LIVE,
    OFFLINE,
}

/**
 * Interactive 2D Floorplan Editor dialog compiling snapped 2D wall chains, doorways, windows, and
 * optional floor/ceiling slabs directly into a [PrimforgeProject] with live [evaluateStudioProjectPreflight]
 * diagnostics, `.pfs` export, Offline Build Studio insertion, and live `StudioPlanRezCoordinator` handoff.
 */
@Composable
fun FloorplanEditorDialog(
    mode: FloorplanEditorMode,
    gridSettings: BuildGridSettings,
    onDismiss: () -> Unit,
    onStatus: (String, Boolean) -> Unit = { _, _ -> },
    initialDocument: FloorplanDocument = FloorplanDocument(),
    connectionState: ConnectionState = if (mode == FloorplanEditorMode.LIVE) ConnectionState.CONNECTED else ConnectionState.DISCONNECTED,
    parcel: ParcelInfo? = null,
    selfId: UUID? = null,
    activeGroupId: UUID? = null,
    groups: List<GroupInfo> = emptyList(),
    rlvaAllowsRez: Boolean = true,
    rlvaAllowsEdit: Boolean = true,
    anchorAvailable: Boolean = mode == FloorplanEditorMode.LIVE,
    targetParcelBudget: Int? = null,
    onRezProject: ((PrimforgeProject) -> Unit)? = null,
    onInsertOfflineProject: ((PrimforgeProject) -> Unit)? = null,
    onQueueOfflineProject: ((PrimforgeProject) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalLinkpointLook.current.densityTokens

    val history = rememberSaveable(
        initialDocument,
        saver = FloorplanEditorHistorySaver,
    ) {
        FloorplanEditorHistory(initialDocument)
    }
    var document by remember(history) { mutableStateOf(history.current) }
    var historyRevision by rememberSaveable { mutableIntStateOf(0) }
    var activeTool by rememberSaveable { mutableStateOf(FloorplanEditorTool.DRAW_WALL) }
    var chainAnchor by rememberSaveable(stateSaver = NullableFloorplanPointSaver) {
        mutableStateOf<FloorplanPoint?>(null)
    }
    var nextIdCounter by rememberSaveable { mutableIntStateOf(1) }
    var exportStatus by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var showDiscardConfirmation by rememberSaveable { mutableStateOf(false) }

    fun commitDoc(next: FloorplanDocument) {
        if (history.commit(next)) {
            document = history.current
            historyRevision++
        }
    }

    val compilation: FloorplanCompilationResult = remember(document) {
        FloorplanCompiler.compile(document)
    }
    val preflight: StudioPlanPreflightResult = remember(
        compilation,
        connectionState,
        parcel,
        selfId,
        activeGroupId,
        groups,
        rlvaAllowsRez,
        rlvaAllowsEdit,
        anchorAvailable,
        targetParcelBudget,
    ) {
        compilation.evaluatePreflight(
            connectionState = connectionState,
            parcel = parcel,
            selfId = selfId,
            activeGroupId = activeGroupId,
            groups = groups,
            rlvaAllowsRez = rlvaAllowsRez,
            rlvaAllowsEdit = rlvaAllowsEdit,
            anchorAvailable = anchorAvailable,
            targetParcelBudget = targetParcelBudget,
        )
    }

    val savePfsLauncher = rememberSafPendingCreateDocumentLauncher(
        mimeType = "application/octet-stream",
    ) { uri, token, metadata ->
        val exportedPrimCount = metadata?.toIntOrNull() ?: compilation.project.prims.size
        val _ = scope.launch {
            var completed = false
            try {
                val writeResult = withContext(Dispatchers.IO) {
                    SafPendingActionStore.writeStagedPayloadToUri(
                        context = context,
                        uri = uri,
                        token = token,
                    )
                }
                writeResult.fold(
                    onSuccess = {
                        completed = true
                        val msg = ViewerResourceBridge.getQuantityStringByName(
                            context = context,
                            name = "world_build_floorplan_export_success",
                            fallbackOne = "Exported %1\$d prim to .pfs",
                            fallbackOther = "Exported %1\$d prims to .pfs",
                            quantity = exportedPrimCount,
                            exportedPrimCount,
                        )
                        exportStatus = msg to false
                        onStatus(msg, false)
                    },
                    onFailure = { err ->
                        val fallbackMessage = ViewerResourceBridge.getStringByName(
                            context = context,
                            name = "world_build_floorplan_export_failed",
                            fallbackText = "Failed to export .pfs",
                        )
                        val msg = err.toUserFacingError(
                            context = context,
                            fallbackMessage = fallbackMessage,
                            logTag = "FloorplanEditorDialog",
                        )
                        exportStatus = msg to true
                        onStatus(msg, true)
                    },
                )
            } catch (ce: CancellationException) {
                if (!completed) {
                    withContext(NonCancellable + Dispatchers.IO) {
                        val _ = SafPendingActionStore.deleteOrphanDocument(context, uri)
                    }
                }
                throw ce
            }
        }
    }

    val canUndo = historyRevision >= 0 && history.canUndo
    val canRedo = historyRevision >= 0 && history.canRedo
    val offlineActionEnabled = compilation.totalPrimCount > 0 && !preflight.hasStructuralBlockers()

    val handleCanvasTap: (FloorplanPoint) -> Unit = { rawPoint ->
        when (activeTool) {
            FloorplanEditorTool.DRAW_WALL -> {
                val snapped = FloorplanGeometryUtils.snapPoint(rawPoint, gridSettings, forceGridSnap = true)
                val anchor = chainAnchor
                if (anchor == null) {
                    chainAnchor = snapped
                } else if (anchor.distanceTo(snapped) >= FloorplanCompiler.MIN_PRIM_DIM_METERS) {
                    val wallId = "wall_${nextIdCounter++}"
                    val newWall = FloorplanWallSegment(id = wallId, start = anchor, end = snapped)
                    commitDoc(document.copy(walls = document.walls + newWall))
                    chainAnchor = snapped
                }
            }

            FloorplanEditorTool.ADD_DOORWAY, FloorplanEditorTool.ADD_WINDOW -> {
                val hit = FloorplanGeometryUtils.findClosestWall(rawPoint, document.walls)
                if (hit != null) {
                    val kind = if (activeTool == FloorplanEditorTool.ADD_DOORWAY) {
                        FloorplanOpeningKind.DOORWAY
                    } else {
                        FloorplanOpeningKind.WINDOW
                    }
                    val opening = FloorplanOpening(
                        id = "open_${nextIdCounter++}",
                        kind = kind,
                        offsetMeters = hit.offsetAlongMeters,
                    )
                    val updatedWalls = document.walls.map { wall ->
                        if (wall.id == hit.wallId) wall.copy(openings = wall.openings + opening) else wall
                    }
                    commitDoc(document.copy(walls = updatedWalls))
                }
            }

            FloorplanEditorTool.ERASE -> {
                val hit = FloorplanGeometryUtils.findClosestWall(rawPoint, document.walls)
                if (hit != null) {
                    val updatedWalls = document.walls.filterNot { it.id == hit.wallId }
                    commitDoc(document.copy(walls = updatedWalls))
                    chainAnchor = null
                }
            }

            FloorplanEditorTool.PAN -> Unit
        }
    }

    val title = viewerStringResource("world_build_floorplan_title", "2D Floorplan Editor")
    val subtitle = viewerStringResource(
        "world_build_floorplan_subtitle",
        "Sketch snapped walls, add doors & windows, and compile to PrimForge (.pfs)",
    )
    val requestDismiss: () -> Unit = {
        if (document != initialDocument || chainAnchor != null) {
            showDiscardConfirmation = true
        } else {
            onDismiss()
        }
    }

    ThemedDialog(
        title = title,
        subtitle = subtitle,
        onDismissRequest = requestDismiss,
        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
        scrollableBody = false,
        dismissButton = {
            ThemedButton(
                onClick = requestDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("floorplan_close"),
            ) {
                Text(viewerStringResource("world_build_studio_close", "Close"))
            }
        },
        confirmButton = {
            when (mode) {
                FloorplanEditorMode.LIVE -> {
                    val rezEnabled = compilation.totalPrimCount > 0 && preflight.canRez && rlvaAllowsRez
                    ThemedButton(
                        enabled = rezEnabled,
                        onClick = { onRezProject?.invoke(compilation.project) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("floorplan_rez_plan"),
                    ) {
                        Text(viewerStringResource("world_build_floorplan_rez_plan", "Rez Plan"))
                    }
                }

                FloorplanEditorMode.OFFLINE -> {
                    ThemedButton(
                        enabled = offlineActionEnabled,
                        onClick = { onInsertOfflineProject?.invoke(compilation.project) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("floorplan_insert_offline"),
                    ) {
                        Text(viewerStringResource("world_build_floorplan_insert_scene", "Insert into Scene"))
                    }
                }
            }
        },
    ) {
        val twoColumn = LocalAdaptiveDialogSpec.current.twoColumn
        val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
        val useTwoPane = twoColumn && !isUnifiedScroll
        val canvasScrollState = rememberScrollState()
        val inspectorScrollState = rememberScrollState()
        val singleColumnScrollState = rememberScrollState()

        Column(
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("floorplan_dialog_root"),
        ) {
            if (!rlvaAllowsRez && mode == FloorplanEditorMode.LIVE) {
                ThemedInlineStatusBanner(
                    message = viewerStringResource(
                        "world_build_floorplan_rlva_blocked",
                        "RLVa rez restrictions block live rezzing in this session.",
                    ),
                    tone = StatusBadgeTone.WARNING,
                    modifier = Modifier.testTag("floorplan_rlva_banner"),
                )
            }

            MovableTwoPaneContainer(
                useTwoPane = useTwoPane,
                layoutKey = Pair(useTwoPane, isUnifiedScroll),
                twoPaneModifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                stackedModifier = if (isUnifiedScroll) {
                    Modifier.fillMaxWidth()
                } else {
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(singleColumnScrollState)
                },
                primaryTwoPaneModifier = {
                    Modifier
                        .weight(1f)
                        .verticalScroll(canvasScrollState)
                },
                secondaryTwoPaneModifier = {
                    Modifier
                        .weight(1f)
                        .verticalScroll(inspectorScrollState)
                },
                horizontalArrangement = Arrangement.spacedBy(density.sectionSpacing),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                primaryContent = { paneModifier ->
                    FloorplanCanvasPane(
                        document = document,
                        activeTool = activeTool,
                        gridSettings = gridSettings,
                        chainAnchor = chainAnchor,
                        canUndo = canUndo,
                        canRedo = canRedo,
                        onSelectTool = { activeTool = it },
                        onUndo = {
                            history.undo()?.let {
                                document = it
                                historyRevision++
                                chainAnchor = null
                            }
                        },
                        onRedo = {
                            history.redo()?.let {
                                document = it
                                historyRevision++
                                chainAnchor = null
                            }
                        },
                        onNewChain = { chainAnchor = null },
                        onAddRoomPreset = {
                            val presetWalls = FloorplanGeometryUtils.createRectangularRoomWalls(
                                widthMeters = 8f,
                                depthMeters = 6f,
                                idPrefix = "room_${nextIdCounter++}",
                            )
                            commitDoc(document.copy(walls = document.walls + presetWalls))
                            chainAnchor = null
                        },
                        onClear = {
                            commitDoc(document.copy(walls = emptyList()))
                            chainAnchor = null
                        },
                        onCanvasTapMeters = handleCanvasTap,
                        modifier = paneModifier,
                    )
                },
                secondaryContent = { paneModifier ->
                    FloorplanInspectorPane(
                        mode = mode,
                        document = document,
                        compilation = compilation,
                        preflight = preflight,
                        offlineActionEnabled = offlineActionEnabled,
                        exportStatus = exportStatus,
                        onDecreaseWallHeight = {
                            val nextH = (document.defaultWallHeightMeters - 0.2f)
                                .coerceAtLeast(FloorplanDocument.MIN_WALL_HEIGHT_METERS)
                            commitDoc(document.copy(defaultWallHeightMeters = nextH))
                        },
                        onIncreaseWallHeight = {
                            val nextH = (document.defaultWallHeightMeters + 0.2f)
                                .coerceAtMost(FloorplanDocument.MAX_WALL_HEIGHT_METERS)
                            commitDoc(document.copy(defaultWallHeightMeters = nextH))
                        },
                        onDecreaseWallThickness = {
                            val nextT = (document.defaultWallThicknessMeters - 0.05f)
                                .coerceAtLeast(FloorplanDocument.MIN_WALL_THICKNESS_METERS)
                            commitDoc(document.copy(defaultWallThicknessMeters = nextT))
                        },
                        onIncreaseWallThickness = {
                            val nextT = (document.defaultWallThicknessMeters + 0.05f)
                                .coerceAtMost(FloorplanDocument.MAX_WALL_THICKNESS_METERS)
                            commitDoc(document.copy(defaultWallThicknessMeters = nextT))
                        },
                        onIncludeFloorChange = { checked ->
                            commitDoc(document.copy(slabs = document.slabs.copy(includeFloor = checked)))
                        },
                        onIncludeCeilingChange = { checked ->
                            commitDoc(document.copy(slabs = document.slabs.copy(includeCeiling = checked)))
                        },
                        onAutoPartitionChange = { split ->
                            commitDoc(
                                document.copy(
                                    linkMode = if (split) {
                                        FloorplanLinkMode.AUTO_PARTITION_LINKSETS
                                    } else {
                                        FloorplanLinkMode.SINGLE_LINKSET
                                    },
                                ),
                            )
                        },
                        onExportPfs = {
                            val projectToWrite = compilation.project
                            val suggestedFileName = "${document.name.ifBlank { "floorplan" }}.pfs"
                            savePfsLauncher.launchWithStagedStream(
                                suggestedFileName = suggestedFileName,
                                metadata = projectToWrite.prims.size.toString(),
                                requireIdle = true,
                                writer = { out ->
                                    val _ = PrimforgeProjectCodec.write(projectToWrite, out)
                                },
                                onStageFailed = { err ->
                                    val fallbackMessage = ViewerResourceBridge.getStringByName(
                                        context = context,
                                        name = "world_build_floorplan_export_failed",
                                        fallbackText = "Failed to export .pfs",
                                    )
                                    val msg = err.toUserFacingError(
                                        context = context,
                                        fallbackMessage = fallbackMessage,
                                        logTag = "FloorplanEditorDialog",
                                    )
                                    exportStatus = msg to true
                                    onStatus(msg, true)
                                },
                                onUnavailable = {
                                    val msg = ViewerResourceBridge.getStringByName(
                                        context = context,
                                        name = "picker_file_unavailable",
                                        fallbackText = "No file picker app is available on this device.",
                                    )
                                    exportStatus = msg to true
                                    onStatus(msg, true)
                                },
                            )
                        },
                        onQueueOfflineProject = onQueueOfflineProject?.let { queue ->
                            { queue(compilation.project) }
                        },
                        modifier = paneModifier,
                    )
                },
            )
        }
    }

    if (showDiscardConfirmation) {
        ConfirmDiscardChangesDialog(
            onDiscard = {
                showDiscardConfirmation = false
                onDismiss()
            },
            onKeepEditing = { showDiscardConfirmation = false },
        )
    }
}

@Composable
private fun FloorplanCanvasPane(
    document: FloorplanDocument,
    activeTool: FloorplanEditorTool,
    gridSettings: BuildGridSettings,
    chainAnchor: FloorplanPoint?,
    canUndo: Boolean,
    canRedo: Boolean,
    onSelectTool: (FloorplanEditorTool) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onNewChain: () -> Unit,
    onAddRoomPreset: () -> Unit,
    onClear: () -> Unit,
    onCanvasTapMeters: (FloorplanPoint) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalLinkpointLook.current.densityTokens
    Column(
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        modifier = modifier.testTag("floorplan_canvas_pane"),
    ) {
        FloorplanToolSelector(
            activeTool = activeTool,
            onToolSelected = onSelectTool,
        )

        // Undo, Redo, New Chain, Room Preset, Clear.
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedChip(
                label = viewerStringResource("world_build_floorplan_undo", "Undo"),
                icon = LinkpointIcons.Action.ResetUndo,
                enabled = canUndo,
                onClick = onUndo,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("floorplan_undo"),
            )
            ThemedChip(
                label = viewerStringResource("world_build_floorplan_redo", "Redo"),
                icon = LinkpointIcons.Action.Refresh,
                enabled = canRedo,
                onClick = onRedo,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("floorplan_redo"),
            )
            ThemedChip(
                label = viewerStringResource("world_build_floorplan_new_chain", "New Chain"),
                icon = LinkpointIcons.Action.Add,
                enabled = chainAnchor != null,
                onClick = onNewChain,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("floorplan_new_chain"),
            )
            ThemedChip(
                label = viewerStringResource("world_build_floorplan_preset_room", "Room 8×6m"),
                icon = LinkpointIcons.World.GridNetwork,
                onClick = onAddRoomPreset,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("floorplan_preset_room"),
            )
            ThemedChip(
                label = viewerStringResource("world_build_floorplan_clear", "Clear"),
                icon = LinkpointIcons.Action.DeleteOutline,
                enabled = document.walls.isNotEmpty() || chainAnchor != null,
                onClick = onClear,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("floorplan_clear"),
            )
        }

        // Interactive 2D Canvas.
        FloorplanCanvas(
            document = document,
            activeTool = activeTool,
            gridSettings = gridSettings,
            chainAnchor = chainAnchor,
            onCanvasTapMeters = onCanvasTapMeters,
        )
    }
}

@Composable
private fun FloorplanInspectorPane(
    mode: FloorplanEditorMode,
    document: FloorplanDocument,
    compilation: FloorplanCompilationResult,
    preflight: StudioPlanPreflightResult,
    offlineActionEnabled: Boolean,
    exportStatus: Pair<String, Boolean>?,
    onDecreaseWallHeight: () -> Unit,
    onIncreaseWallHeight: () -> Unit,
    onDecreaseWallThickness: () -> Unit,
    onIncreaseWallThickness: () -> Unit,
    onIncludeFloorChange: (Boolean) -> Unit,
    onIncludeCeilingChange: (Boolean) -> Unit,
    onAutoPartitionChange: (Boolean) -> Unit,
    onExportPfs: () -> Unit,
    onQueueOfflineProject: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val stackSteppers = currentEffectiveFontScale() >= FLOORPLAN_STEPPER_STACK_FONT_SCALE
    Column(
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        modifier = modifier.testTag("floorplan_inspector_pane"),
    ) {
        // Wall height & thickness steppers.
        val heightLabel = viewerStringResource(
            "world_build_floorplan_wall_height",
            "Height %1\$sm",
            LocaleFormatters.formatTrimmedDecimal(document.defaultWallHeightMeters.toDouble(), maxDecimals = 2),
        )
        val heightDecreaseCd = viewerStringResource(
            "world_build_floorplan_wall_height_dec_cd",
            "Decrease wall height",
        )
        val heightIncreaseCd = viewerStringResource(
            "world_build_floorplan_wall_height_inc_cd",
            "Increase wall height",
        )
        val thicknessLabel = viewerStringResource(
            "world_build_floorplan_wall_thickness",
            "Thick %1\$sm",
            LocaleFormatters.formatTrimmedDecimal(document.defaultWallThicknessMeters.toDouble(), maxDecimals = 2),
        )
        val thicknessDecreaseCd = viewerStringResource(
            "world_build_floorplan_wall_thickness_dec_cd",
            "Decrease wall thickness",
        )
        val thicknessIncreaseCd = viewerStringResource(
            "world_build_floorplan_wall_thickness_inc_cd",
            "Increase wall thickness",
        )
        if (stackSteppers) {
            Column(
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                modifier = Modifier.fillMaxWidth(),
            ) {
                FloorplanStepperControl(
                    label = heightLabel,
                    decreaseTag = "floorplan_height_dec",
                    increaseTag = "floorplan_height_inc",
                    decreaseContentDescription = heightDecreaseCd,
                    increaseContentDescription = heightIncreaseCd,
                    onDecrease = onDecreaseWallHeight,
                    onIncrease = onIncreaseWallHeight,
                    modifier = Modifier.fillMaxWidth(),
                )
                FloorplanStepperControl(
                    label = thicknessLabel,
                    decreaseTag = "floorplan_thickness_dec",
                    increaseTag = "floorplan_thickness_inc",
                    decreaseContentDescription = thicknessDecreaseCd,
                    increaseContentDescription = thicknessIncreaseCd,
                    onDecrease = onDecreaseWallThickness,
                    onIncrease = onIncreaseWallThickness,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                FloorplanStepperControl(
                    label = heightLabel,
                    decreaseTag = "floorplan_height_dec",
                    increaseTag = "floorplan_height_inc",
                    decreaseContentDescription = heightDecreaseCd,
                    increaseContentDescription = heightIncreaseCd,
                    onDecrease = onDecreaseWallHeight,
                    onIncrease = onIncreaseWallHeight,
                )
                FloorplanStepperControl(
                    label = thicknessLabel,
                    decreaseTag = "floorplan_thickness_dec",
                    increaseTag = "floorplan_thickness_inc",
                    decreaseContentDescription = thicknessDecreaseCd,
                    increaseContentDescription = thicknessIncreaseCd,
                    onDecrease = onDecreaseWallThickness,
                    onIncrease = onIncreaseWallThickness,
                )
            }
        }

        // Slab toggles.
        ThemedSwitchRow(
            title = viewerStringResource("world_build_floorplan_floor_slab", "Include Floor Slab"),
            checked = document.slabs.includeFloor,
            onCheckedChange = onIncludeFloorChange,
            modifier = Modifier.testTag("floorplan_toggle_floor_slab"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("world_build_floorplan_ceiling_slab", "Include Ceiling Slab"),
            checked = document.slabs.includeCeiling,
            onCheckedChange = onIncludeCeilingChange,
            modifier = Modifier.testTag("floorplan_toggle_ceiling_slab"),
        )

        if (compilation.requiresMultipleLinksets || document.linkMode == FloorplanLinkMode.AUTO_PARTITION_LINKSETS) {
            ThemedSwitchRow(
                title = viewerStringResource(
                    "world_build_floorplan_auto_partition",
                    "Auto-Split Large Floorplan into Multiple Linksets",
                ),
                checked = document.linkMode == FloorplanLinkMode.AUTO_PARTITION_LINKSETS,
                onCheckedChange = onAutoPartitionChange,
                modifier = Modifier.testTag("floorplan_toggle_auto_partition"),
            )
        }

        // Live preflight & Land Impact budget card.
        FloorplanPreflightCard(
            mode = mode,
            compilation = compilation,
            preflight = preflight,
        )

        // Secondary actions: Export .pfs and (in offline mode) Queue Outbox.
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedChip(
                label = viewerStringResource("world_build_floorplan_export_pfs", "Export .pfs"),
                icon = LinkpointIcons.Action.UploadFile,
                enabled = compilation.totalPrimCount > 0,
                onClick = onExportPfs,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("floorplan_export_pfs"),
            )
            if (mode == FloorplanEditorMode.OFFLINE && onQueueOfflineProject != null) {
                ThemedChip(
                    label = viewerStringResource("world_build_floorplan_queue_outbox", "Queue for Sync"),
                    icon = LinkpointIcons.System.CloudUpload,
                    enabled = offlineActionEnabled,
                    onClick = onQueueOfflineProject,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("floorplan_queue_outbox"),
                )
            }
        }

        if (exportStatus != null) {
            ThemedInlineStatusBanner(
                message = exportStatus.first,
                tone = if (exportStatus.second) StatusBadgeTone.ERROR else StatusBadgeTone.POSITIVE,
                modifier = Modifier.testTag("floorplan_export_status"),
            )
        }
    }
}

@Composable
private fun FloorplanToolSelector(
    activeTool: FloorplanEditorTool,
    onToolSelected: (FloorplanEditorTool) -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens

    // Tool selector chips (48dp minimum touch targets).
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        modifier = Modifier
            .selectableGroup()
            .testTag("floorplan_tool_group"),
    ) {
        FloorplanToolChip(
            label = viewerStringResource("world_build_floorplan_tool_wall", "Wall"),
            icon = LinkpointIcons.Action.Edit,
            selected = activeTool == FloorplanEditorTool.DRAW_WALL,
            tag = "floorplan_tool_draw_wall",
            onClick = { onToolSelected(FloorplanEditorTool.DRAW_WALL) },
        )
        FloorplanToolChip(
            label = viewerStringResource("world_build_floorplan_tool_door", "Doorway"),
            icon = LinkpointIcons.Action.AddBox,
            selected = activeTool == FloorplanEditorTool.ADD_DOORWAY,
            tag = "floorplan_tool_add_doorway",
            onClick = { onToolSelected(FloorplanEditorTool.ADD_DOORWAY) },
        )
        FloorplanToolChip(
            label = viewerStringResource("world_build_floorplan_tool_window", "Window"),
            icon = LinkpointIcons.Layout.Layers,
            selected = activeTool == FloorplanEditorTool.ADD_WINDOW,
            tag = "floorplan_tool_add_window",
            onClick = { onToolSelected(FloorplanEditorTool.ADD_WINDOW) },
        )
        FloorplanToolChip(
            label = viewerStringResource("world_build_floorplan_tool_erase", "Erase"),
            icon = LinkpointIcons.Action.DeleteOutline,
            selected = activeTool == FloorplanEditorTool.ERASE,
            tag = "floorplan_tool_erase",
            onClick = { onToolSelected(FloorplanEditorTool.ERASE) },
        )
        FloorplanToolChip(
            label = viewerStringResource("world_build_floorplan_tool_pan", "Pan"),
            icon = LinkpointIcons.Action.MoveObject,
            selected = activeTool == FloorplanEditorTool.PAN,
            tag = "floorplan_tool_pan",
            onClick = { onToolSelected(FloorplanEditorTool.PAN) },
        )
    }
}

@Composable
private fun FloorplanToolChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    ThemedChip(
        label = label,
        icon = icon,
        selected = selected,
        role = Role.RadioButton,
        onClick = onClick,
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag(tag),
    )
}

private val FLOORPLAN_STEPPER_INLINE_MIN_WIDTH = 260.dp
private const val FLOORPLAN_STEPPER_STACK_FONT_SCALE = 1.5f

@Composable
private fun FloorplanStepperControl(
    label: String,
    decreaseTag: String,
    increaseTag: String,
    decreaseContentDescription: String,
    increaseContentDescription: String,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val effectiveFontScale = currentEffectiveFontScale()
    BoxWithConstraints(modifier = modifier) {
        val stackControls = effectiveFontScale >= FLOORPLAN_STEPPER_STACK_FONT_SCALE ||
            maxWidth < FLOORPLAN_STEPPER_INLINE_MIN_WIDTH
        if (stackControls) {
            Column(
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.fillMaxWidth(),
                )
                ThemedFlowActionRow(
                    horizontalSpacing = density.listSpacing,
                    verticalSpacing = density.listSpacing,
                    itemVerticalAlignment = Alignment.CenterVertically,
                    fillMaxWidth = true,
                ) {
                    ThemedChip(
                        label = "-",
                        icon = LinkpointIcons.Action.Decrease,
                        contentDescription = decreaseContentDescription,
                        onClick = onDecrease,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag(decreaseTag),
                    )
                    ThemedChip(
                        label = "+",
                        icon = LinkpointIcons.Action.Add,
                        contentDescription = increaseContentDescription,
                        onClick = onIncrease,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag(increaseTag),
                    )
                }
            }
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                ThemedChip(
                    label = "-",
                    icon = LinkpointIcons.Action.Decrease,
                    contentDescription = decreaseContentDescription,
                    onClick = onDecrease,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag(decreaseTag),
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                ThemedChip(
                    label = "+",
                    icon = LinkpointIcons.Action.Add,
                    contentDescription = increaseContentDescription,
                    onClick = onIncrease,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag(increaseTag),
                )
            }
        }
    }
}

@Composable
private fun FloorplanPreflightCard(
    mode: FloorplanEditorMode,
    compilation: FloorplanCompilationResult,
    preflight: StudioPlanPreflightResult,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val widthStr = LocaleFormatters.formatTrimmedDecimal(compilation.boundingWidthMeters.toDouble(), maxDecimals = 1)
    val depthStr = LocaleFormatters.formatTrimmedDecimal(compilation.boundingDepthMeters.toDouble(), maxDecimals = 1)
    val spanStr = LocaleFormatters.formatTrimmedDecimal(compilation.maxSpanMeters.toDouble(), maxDecimals = 1)

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("floorplan_preflight_card"),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = viewerStringResource(
                    "world_build_floorplan_budget_summary",
                    "Prims: %1\$d · Land Impact: ~%2\$d · Linksets: %3\$d",
                    compilation.totalPrimCount,
                    compilation.advisoryLandImpact.landImpact,
                    compilation.linksetCount,
                ),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("floorplan_budget_summary"),
            )
            Text(
                text = viewerStringResource(
                    "world_build_floorplan_dimensions_summary",
                    "Footprint: %1\$sm × %2\$sm · Max span: %3\$sm (limit %4\$dm)",
                    widthStr,
                    depthStr,
                    spanStr,
                    LinksetRules.MAX_LINK_DISTANCE_METERS.toInt(),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("floorplan_dimensions_summary"),
            )

            val warnings = buildPreflightMessages(mode = mode, compilation = compilation, preflight = preflight)
            if (warnings.isEmpty() && compilation.totalPrimCount > 0) {
                ThemedInlineStatusBanner(
                    message = viewerStringResource(
                        "world_build_floorplan_preflight_ready",
                        "Preflight passed — ready to export, insert, or rez.",
                    ),
                    tone = StatusBadgeTone.POSITIVE,
                    modifier = Modifier.testTag("floorplan_preflight_ok"),
                )
            } else {
                for ((idx, warning) in warnings.withIndex()) {
                    ThemedInlineStatusBanner(
                        message = warning.first,
                        tone = warning.second,
                        modifier = Modifier.testTag("floorplan_preflight_warning_$idx"),
                    )
                }
            }
        }
    }
}

internal fun StudioPlanPreflightResult.hasStructuralBlockers(): Boolean = blockers.any {
    it is StudioPlanPreflightBlocker.LinksetLimitExceeded ||
        it is StudioPlanPreflightBlocker.LinksetDistanceExceeded
}

@Composable
private fun buildPreflightMessages(
    mode: FloorplanEditorMode,
    compilation: FloorplanCompilationResult,
    preflight: StudioPlanPreflightResult,
): List<Pair<String, StatusBadgeTone>> {
    val messages = ArrayList<Pair<String, StatusBadgeTone>>()
    if (compilation.totalPrimCount == 0) {
        val _ = messages.add(
            viewerStringResource(
                "world_build_floorplan_preflight_empty",
                "Tap the grid to draw walls or choose Room 8×6m to begin.",
            ) to StatusBadgeTone.NEUTRAL,
        )
        return messages
    }
    for (blocker in preflight.blockers) {
        when (blocker) {
            is StudioPlanPreflightBlocker.LinksetLimitExceeded -> {
                val _ = messages.add(
                    viewerPluralStringResource(
                        "world_build_floorplan_preflight_linkset_limit_exceeded",
                        "Exceeds %1\$d-prim single linkset limit (%2\$d prim). Enable Auto-Split Linksets.",
                        "Exceeds %1\$d-prim single linkset limit (%2\$d prims). Enable Auto-Split Linksets.",
                        blocker.primCount,
                        blocker.maxPrims,
                        blocker.primCount,
                    ) to StatusBadgeTone.ERROR,
                )
            }

            is StudioPlanPreflightBlocker.LinksetDistanceExceeded -> {
                val _ = messages.add(
                    viewerStringResource(
                        "world_build_floorplan_preflight_linkset_span_exceeded",
                        "Exceeds %1\$dm linkset span limit (%2\$sm). Enable Auto-Split Linksets.",
                        blocker.maxAllowedMeters.toInt(),
                        LocaleFormatters.formatTrimmedDecimal(blocker.maxDistanceMeters.toDouble(), 1),
                    ) to StatusBadgeTone.ERROR,
                )
            }

            is StudioPlanPreflightBlocker.InsufficientPrimCapacity -> {
                if (mode == FloorplanEditorMode.LIVE) {
                    val _ = messages.add(
                        viewerPluralStringResource(
                            "world_build_floorplan_preflight_parcel_capacity_exceeded",
                            "Parcel capacity exceeded: needs %1\$d prim, only %2\$d available.",
                            "Parcel capacity exceeded: needs %1\$d prims, only %2\$d available.",
                            blocker.required,
                            blocker.required,
                            blocker.available,
                        ) to StatusBadgeTone.ERROR,
                    )
                }
            }

            StudioPlanPreflightBlocker.ParcelCreateDenied -> {
                if (mode == FloorplanEditorMode.LIVE) {
                    val _ = messages.add(
                        viewerStringResource(
                            "world_build_floorplan_preflight_parcel_create_denied",
                            "Parcel permissions do not allow creating objects here.",
                        ) to StatusBadgeTone.ERROR,
                    )
                }
            }

            StudioPlanPreflightBlocker.RlvaRezRestricted -> {
                if (mode == FloorplanEditorMode.LIVE) {
                    val _ = messages.add(
                        viewerStringResource(
                            "world_build_floorplan_preflight_rlva_rez_restricted",
                            "RLVa restricts rezzing objects.",
                        ) to StatusBadgeTone.WARNING,
                    )
                }
            }

            StudioPlanPreflightBlocker.NotConnected -> {
                if (mode == FloorplanEditorMode.LIVE) {
                    val _ = messages.add(
                        viewerStringResource(
                            "world_build_floorplan_preflight_not_connected",
                            "Not connected to a simulator. Export .pfs to rez later.",
                        ) to StatusBadgeTone.WARNING,
                    )
                }
            }

            StudioPlanPreflightBlocker.ParcelUnavailable -> {
                if (mode == FloorplanEditorMode.LIVE) {
                    val _ = messages.add(
                        viewerStringResource(
                            "world_build_floorplan_preflight_parcel_unavailable",
                            "Parcel information unavailable for preflight.",
                        ) to StatusBadgeTone.WARNING,
                    )
                }
            }

            StudioPlanPreflightBlocker.AnchorUnavailable -> {
                if (mode == FloorplanEditorMode.LIVE) {
                    val _ = messages.add(
                        viewerStringResource(
                            "world_build_floorplan_preflight_anchor_unavailable",
                            "Rez anchor position unavailable.",
                        ) to StatusBadgeTone.WARNING,
                    )
                }
            }

            StudioPlanPreflightBlocker.RlvaEditRestricted,
            StudioPlanPreflightBlocker.EmptyPlan,
            is StudioPlanPreflightBlocker.InPlaceUpdateApprovalRequired,
            is StudioPlanPreflightBlocker.UploadFeeQuoteRequired,
            is StudioPlanPreflightBlocker.UploadFeeApprovalRequired,
            -> Unit
        }
    }
    if (preflight.offlineBudgetEvaluation?.isOverBudget == true) {
        val budget = preflight.offlineBudgetEvaluation?.targetBudget
        if (budget != null) {
            val _ = messages.add(
                viewerStringResource(
                    "world_build_floorplan_preflight_over_budget",
                    "Advisory Land Impact (~%1\$d) exceeds target parcel budget (%2\$d).",
                    compilation.advisoryLandImpact.landImpact,
                    budget,
                ) to StatusBadgeTone.WARNING,
            )
        }
    }
    return messages
}

private const val FLOORPLAN_HISTORY_SAVER_VERSION = 1
internal const val MAX_SAVED_FLOORPLAN_HISTORY_ENTRIES = 16
internal const val MAX_SAVED_FLOORPLAN_HISTORY_BYTES = 64 * 1024

internal val NullableFloorplanPointSaver: Saver<FloorplanPoint?, Any> = Saver(
    save = { point ->
        if (point == null) FloatArray(0) else floatArrayOf(point.x, point.y)
    },
    restore = { saved ->
        val coords = saved as? FloatArray ?: return@Saver null
        if (coords.size < 2) return@Saver null
        val x = coords[0]
        val y = coords[1]
        if (!x.isFinite() || !y.isFinite()) return@Saver null
        FloorplanPoint(x = x, y = y)
    },
)

internal val FloorplanEditorHistorySaver: Saver<FloorplanEditorHistory, Any> = Saver(
    save = { history ->
        encodeFloorplanHistorySnapshot(
            snapshot = history.snapshot(maxEntriesPerStack = MAX_SAVED_FLOORPLAN_HISTORY_ENTRIES),
            maxBytes = MAX_SAVED_FLOORPLAN_HISTORY_BYTES,
        )
    },
    restore = { saved ->
        val bytes = saved as? ByteArray ?: return@Saver null
        val snapshot = decodeFloorplanHistorySnapshot(bytes) ?: return@Saver null
        FloorplanEditorHistory.fromSnapshot(snapshot)
    },
)

internal fun encodeFloorplanHistorySnapshot(
    snapshot: FloorplanEditorHistorySnapshot,
    maxBytes: Int = MAX_SAVED_FLOORPLAN_HISTORY_BYTES,
): ByteArray {
    val currentBytes = encodeFloorplanDocument(snapshot.current)
    var usedBytes = 16 + currentBytes.size

    val undoEncoded = mutableListOf<ByteArray>()
    for (entry in snapshot.undoStack.takeLast(MAX_SAVED_FLOORPLAN_HISTORY_ENTRIES).asReversed()) {
        val encoded = encodeFloorplanDocument(entry)
        if (usedBytes + 4 + encoded.size > maxBytes) break
        usedBytes += 4 + encoded.size
        val _ = undoEncoded.add(encoded)
    }
    undoEncoded.reverse()

    val redoEncoded = mutableListOf<ByteArray>()
    for (entry in snapshot.redoStack.takeLast(MAX_SAVED_FLOORPLAN_HISTORY_ENTRIES).asReversed()) {
        val encoded = encodeFloorplanDocument(entry)
        if (usedBytes + 4 + encoded.size > maxBytes) break
        usedBytes += 4 + encoded.size
        val _ = redoEncoded.add(encoded)
    }
    redoEncoded.reverse()

    val out = ByteArrayOutputStream(usedBytes.coerceAtLeast(32))
    DataOutputStream(out).use { data ->
        data.writeInt(FLOORPLAN_HISTORY_SAVER_VERSION)
        data.writeInt(currentBytes.size)
        data.write(currentBytes)
        data.writeInt(undoEncoded.size)
        for (entry in undoEncoded) {
            data.writeInt(entry.size)
            data.write(entry)
        }
        data.writeInt(redoEncoded.size)
        for (entry in redoEncoded) {
            data.writeInt(entry.size)
            data.write(entry)
        }
    }
    return out.toByteArray()
}

internal fun decodeFloorplanHistorySnapshot(bytes: ByteArray): FloorplanEditorHistorySnapshot? = runCatching {
    DataInputStream(ByteArrayInputStream(bytes)).use { data ->
        if (data.readInt() != FLOORPLAN_HISTORY_SAVER_VERSION) return null
        val currentLen = data.readInt()
        if (currentLen < 0 || currentLen > bytes.size) return null
        val currentBytes = ByteArray(currentLen)
        data.readFully(currentBytes)
        val current = decodeFloorplanDocument(currentBytes) ?: return null

        val undoCount = data.readInt()
        if (undoCount < 0 || undoCount > FloorplanEditorHistory.DEFAULT_MAX_ENTRIES) return null
        val undoStack = ArrayList<FloorplanDocument>(undoCount)
        repeat(undoCount) {
            val len = data.readInt()
            if (len < 0 || len > bytes.size) return null
            val entryBytes = ByteArray(len)
            data.readFully(entryBytes)
            val entry = decodeFloorplanDocument(entryBytes) ?: return null
            val _ = undoStack.add(entry)
        }

        val redoCount = data.readInt()
        if (redoCount < 0 || redoCount > FloorplanEditorHistory.DEFAULT_MAX_ENTRIES) return null
        val redoStack = ArrayList<FloorplanDocument>(redoCount)
        repeat(redoCount) {
            val len = data.readInt()
            if (len < 0 || len > bytes.size) return null
            val entryBytes = ByteArray(len)
            data.readFully(entryBytes)
            val entry = decodeFloorplanDocument(entryBytes) ?: return null
            val _ = redoStack.add(entry)
        }

        FloorplanEditorHistorySnapshot(
            current = current,
            undoStack = undoStack,
            redoStack = redoStack,
        )
    }
}.getOrNull()

private fun encodeFloorplanDocument(document: FloorplanDocument): ByteArray {
    val out = ByteArrayOutputStream()
    DataOutputStream(out).use { data ->
        data.writeUTF(document.name)
        data.writeFloat(document.defaultWallHeightMeters)
        data.writeFloat(document.defaultWallThicknessMeters)
        data.writeBoolean(document.slabs.includeFloor)
        data.writeBoolean(document.slabs.includeCeiling)
        data.writeFloat(document.slabs.slabThicknessMeters)
        data.writeUTF(document.linkMode.name)
        data.writeInt(document.walls.size)
        for (wall in document.walls) {
            data.writeUTF(wall.id)
            data.writeFloat(wall.start.x)
            data.writeFloat(wall.start.y)
            data.writeFloat(wall.end.x)
            data.writeFloat(wall.end.y)
            val height = wall.heightMeters
            data.writeBoolean(height != null)
            if (height != null) data.writeFloat(height)
            val thickness = wall.thicknessMeters
            data.writeBoolean(thickness != null)
            if (thickness != null) data.writeFloat(thickness)
            data.writeInt(wall.openings.size)
            for (opening in wall.openings) {
                data.writeUTF(opening.id)
                data.writeUTF(opening.kind.name)
                data.writeFloat(opening.offsetMeters)
                data.writeFloat(opening.widthMeters)
                data.writeFloat(opening.sillHeightMeters)
                data.writeFloat(opening.heightMeters)
            }
        }
    }
    return out.toByteArray()
}

private fun decodeFloorplanDocument(bytes: ByteArray): FloorplanDocument? = runCatching {
    DataInputStream(ByteArrayInputStream(bytes)).use { data ->
        val name = data.readUTF()
        val defaultWallHeight = data.readFloat()
        val defaultWallThickness = data.readFloat()
        val includeFloor = data.readBoolean()
        val includeCeiling = data.readBoolean()
        val slabThickness = data.readFloat()
        val linkMode = FloorplanLinkMode.valueOf(data.readUTF())
        val wallCount = data.readInt()
        if (wallCount < 0) return null
        val walls = ArrayList<FloorplanWallSegment>(wallCount)
        repeat(wallCount) {
            val id = data.readUTF()
            val startX = data.readFloat()
            val startY = data.readFloat()
            val endX = data.readFloat()
            val endY = data.readFloat()
            val heightMeters = if (data.readBoolean()) data.readFloat() else null
            val thicknessMeters = if (data.readBoolean()) data.readFloat() else null
            val openingCount = data.readInt()
            if (openingCount < 0) return null
            val openings = ArrayList<FloorplanOpening>(openingCount)
            repeat(openingCount) {
                val openingId = data.readUTF()
                val kind = FloorplanOpeningKind.valueOf(data.readUTF())
                val offsetMeters = data.readFloat()
                val widthMeters = data.readFloat()
                val sillHeightMeters = data.readFloat()
                val openingHeightMeters = data.readFloat()
                val _ = openings.add(
                    FloorplanOpening(
                        id = openingId,
                        kind = kind,
                        offsetMeters = offsetMeters,
                        widthMeters = widthMeters,
                        sillHeightMeters = sillHeightMeters,
                        heightMeters = openingHeightMeters,
                    ),
                )
            }
            val _ = walls.add(
                FloorplanWallSegment(
                    id = id,
                    start = FloorplanPoint(startX, startY),
                    end = FloorplanPoint(endX, endY),
                    heightMeters = heightMeters,
                    thicknessMeters = thicknessMeters,
                    openings = openings,
                ),
            )
        }
        FloorplanDocument(
            name = name,
            walls = walls,
            defaultWallHeightMeters = defaultWallHeight,
            defaultWallThicknessMeters = defaultWallThickness,
            slabs = FloorplanSlabOptions(
                includeFloor = includeFloor,
                includeCeiling = includeCeiling,
                slabThicknessMeters = slabThickness,
            ),
            linkMode = linkMode,
        )
    }
}.getOrNull()
