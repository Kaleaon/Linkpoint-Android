package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.scene.AlignAxis
import app.linkpoint.core.scene.AlignEdge
import app.linkpoint.core.scene.AlignMode
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.BuildTransformGridSolver
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PrimAlignSolver
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TransformAxis
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.BuildShapeClipboard
import app.linkpoint.viewer.DesktopBuildCommand
import app.linkpoint.viewer.R
import app.linkpoint.viewer.UnpackProgressState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.BuildStudioExtendedFields
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.EditHistoryStack
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSelectionActionBar
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.ThemedToolPanelCollapseButton
import app.linkpoint.viewer.ui.components.ThemedUndoRedoHeaderActions
import app.linkpoint.viewer.ui.components.rememberBuildStudioUndoState
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.abs

@Composable
internal fun BuildStudioSizeSection(
    host: ViewerHost? = null,
    transformFields: BuildStudioTransformFields,
    gridSettings: BuildGridSettings,
    decimals: Int,
    copiedSize: Vec3?,
    isObjectLocked: Boolean,
    invalidNumberMsg: String,
    fixInvalidNumbersStatus: String,
    copiedSizeStatus: String,
    pastedSizeStatus: String,
    sizeRatioLockedStatus: String,
    sizeRatioUnlockedStatus: String,
    onCopySize: (Vec3) -> Unit = { size ->
        host?.buildTransformClipboard?.let { clipboard ->
            clipboard.value = clipboard.value.copy(size = size)
        }
    },
    onUpdateGridSettings: ((BuildGridSettings) -> BuildGridSettings) -> Unit = { transform ->
        host?.updateBuildGridSettings(transform)
    },
    onStatus: (String, Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val onSizeAxisChange: (ScaleAxis, String) -> Unit = { axis, raw ->
        if (!transformFields.lockSizeAspectRatio) {
            when (axis) {
                ScaleAxis.X -> {
                    transformFields.sx = raw
                    if (transformFields.errors.sx != null) transformFields.errors = transformFields.errors.copy(sx = null)
                }

                ScaleAxis.Y -> {
                    transformFields.sy = raw
                    if (transformFields.errors.sy != null) transformFields.errors = transformFields.errors.copy(sy = null)
                }

                ScaleAxis.Z -> {
                    transformFields.sz = raw
                    if (transformFields.errors.sz != null) transformFields.errors = transformFields.errors.copy(sz = null)
                }
            }
        } else {
            val parsed = if (hasTrailingDecimalSeparator(raw)) null else LocaleFormatters.parseDecimalFloat(raw)
            if (parsed == null || parsed <= 0f) {
                when (axis) {
                    ScaleAxis.X -> {
                        transformFields.sx = raw
                        if (transformFields.errors.sx != null) transformFields.errors = transformFields.errors.copy(sx = null)
                    }

                    ScaleAxis.Y -> {
                        transformFields.sy = raw
                        if (transformFields.errors.sy != null) transformFields.errors = transformFields.errors.copy(sy = null)
                    }

                    ScaleAxis.Z -> {
                        transformFields.sz = raw
                        if (transformFields.errors.sz != null) transformFields.errors = transformFields.errors.copy(sz = null)
                    }
                }
            } else {
                val scaled = computeProportionalScale(
                    editedAxis = axis,
                    newValue = parsed,
                    anchor = transformFields.scaleRatioAnchor,
                    range = BUILD_SIZE_RANGE,
                )
                val scaledEdited = when (axis) {
                    ScaleAxis.X -> scaled.x
                    ScaleAxis.Y -> scaled.y
                    ScaleAxis.Z -> scaled.z
                }
                val wasClamped = abs(scaledEdited - parsed) > 1e-4f
                val editedText = if (wasClamped) LocaleFormatters.formatDecimal(scaledEdited, decimals = decimals) else raw
                transformFields.sx = if (axis == ScaleAxis.X) editedText else LocaleFormatters.formatDecimal(scaled.x, decimals = decimals)
                transformFields.sy = if (axis == ScaleAxis.Y) editedText else LocaleFormatters.formatDecimal(scaled.y, decimals = decimals)
                transformFields.sz = if (axis == ScaleAxis.Z) editedText else LocaleFormatters.formatDecimal(scaled.z, decimals = decimals)
                if (transformFields.errors.sx != null || transformFields.errors.sy != null || transformFields.errors.sz != null) {
                    transformFields.errors = transformFields.errors.copy(sx = null, sy = null, sz = null)
                }
            }
        }
    }
    TransformSectionHeader(
        title = stringResource(R.string.world_build_studio_size_section),
        copyContentDescription = stringResource(R.string.world_build_studio_copy_size_cd),
        pasteContentDescription = stringResource(R.string.world_build_studio_paste_size_cd),
        pasteEnabled = !isObjectLocked && copiedSize != null,
        copyTag = "build_copy_size",
        pasteTag = "build_paste_size",
        leadingActions = {
            ThemedIconButton(
                onClick = {
                    val nextLocked = !transformFields.lockSizeAspectRatio
                    if (nextLocked) {
                        val parsedSx = LocaleFormatters.parseDecimalFloat(transformFields.sx)
                        val parsedSy = LocaleFormatters.parseDecimalFloat(transformFields.sy)
                        val parsedSz = LocaleFormatters.parseDecimalFloat(transformFields.sz)
                        if (parsedSx != null && parsedSx > 0f &&
                            parsedSy != null && parsedSy > 0f &&
                            parsedSz != null && parsedSz > 0f
                        ) {
                            transformFields.reanchorScaleRatio(Vec3(parsedSx, parsedSy, parsedSz))
                        }
                    }
                    transformFields.lockSizeAspectRatio = nextLocked
                    onStatus(
                        if (nextLocked) sizeRatioLockedStatus else sizeRatioUnlockedStatus,
                        false,
                    )
                },
                enabled = !isObjectLocked,
                checked = transformFields.lockSizeAspectRatio,
                stateDescription = stringResource(
                    if (transformFields.lockSizeAspectRatio) {
                        R.string.world_build_studio_size_lock_ratio_state_on
                    } else {
                        R.string.world_build_studio_size_lock_ratio_state_off
                    },
                ),
                modifier = Modifier.testTag("build_size_lock_ratio"),
            ) {
                Icon(
                    imageVector = if (transformFields.lockSizeAspectRatio) {
                        LinkpointIcons.Action.LinkSlurl
                    } else {
                        LinkpointIcons.Action.Unlink
                    },
                    contentDescription = stringResource(
                        if (transformFields.lockSizeAspectRatio) {
                            R.string.world_build_studio_size_unlock_ratio_cd
                        } else {
                            R.string.world_build_studio_size_lock_ratio_cd
                        },
                    ),
                    modifier = Modifier.size(18.dp),
                )
            }
        },
        onCopy = {
            val parsedSx = LocaleFormatters.parseDecimalFloat(transformFields.sx)
            val parsedSy = LocaleFormatters.parseDecimalFloat(transformFields.sy)
            val parsedSz = LocaleFormatters.parseDecimalFloat(transformFields.sz)
            transformFields.errors = transformFields.errors.copy(
                sx = if (parsedSx == null) invalidNumberMsg else null,
                sy = if (parsedSy == null) invalidNumberMsg else null,
                sz = if (parsedSz == null) invalidNumberMsg else null,
            )
            if (parsedSx == null || parsedSy == null || parsedSz == null) {
                onStatus(fixInvalidNumbersStatus, true)
            } else {
                onCopySize(Vec3(parsedSx, parsedSy, parsedSz))
                onStatus(copiedSizeStatus, false)
            }
        },
        onPaste = {
            val copied = copiedSize ?: return@TransformSectionHeader
            transformFields.sx = LocaleFormatters.formatDecimal(copied.x, decimals = decimals)
            transformFields.sy = LocaleFormatters.formatDecimal(copied.y, decimals = decimals)
            transformFields.sz = LocaleFormatters.formatDecimal(copied.z, decimals = decimals)
            transformFields.reanchorScaleRatio(copied)
            transformFields.errors = transformFields.errors.copy(sx = null, sy = null, sz = null)
            onStatus(pastedSizeStatus, false)
        },
    )
    BuildStudioSizeStretchToggles(
        stretchBothSides = gridSettings.stretchBothSides,
        stretchTextures = gridSettings.stretchTextures,
        enabled = !isObjectLocked,
        onToggleBothSides = { enabled ->
            onUpdateGridSettings { it.copy(stretchBothSides = enabled) }
        },
        onToggleStretchTextures = { enabled ->
            onUpdateGridSettings { it.copy(stretchTextures = enabled) }
        },
    )
    val snapStepOption = if (gridSettings.snapEnabled) {
        val stepVal = gridSettings.effectiveLinearStepMeters
        AxisStepOption(
            step = stepVal,
            label = "${LocaleFormatters.formatTrimmedDecimal(stepVal.toDouble(), maxDecimals = 3)}m",
        )
    } else {
        null
    }
    ResponsiveAxisTripleRow(
        firstValue = transformFields.sx,
        onFirstChange = { onSizeAxisChange(ScaleAxis.X, it) },
        firstLabel = stringResource(R.string.world_build_studio_size_x),
        secondValue = transformFields.sy,
        onSecondChange = { onSizeAxisChange(ScaleAxis.Y, it) },
        secondLabel = stringResource(R.string.world_build_studio_size_y),
        thirdValue = transformFields.sz,
        onThirdChange = { onSizeAxisChange(ScaleAxis.Z, it) },
        thirdLabel = stringResource(R.string.world_build_studio_size_z),
        host = host,
        firstTag = "build_size_x",
        secondTag = "build_size_y",
        thirdTag = "build_size_z",
        firstError = transformFields.errors.sx,
        secondError = transformFields.errors.sy,
        thirdError = transformFields.errors.sz,
        stepOptions = POSITION_SIZE_STEPS,
        overrideStepOption = snapStepOption,
        decimals = decimals,
        valueRange = BUILD_SIZE_RANGE,
        stepTagPrefix = "build_size",
        enabled = !isObjectLocked,
        onCustomNudge = if (gridSettings.snapEnabled) {
            { axis, direction, step ->
                val raw = when (axis) {
                    TransformAxis.X -> transformFields.sx
                    TransformAxis.Y -> transformFields.sy
                    TransformAxis.Z -> transformFields.sz
                }
                val current = LocaleFormatters.parseDecimalFloat(raw) ?: BUILD_SIZE_RANGE.start
                val snapped = BuildTransformGridSolver.quantize(current + direction * step, step)
                    .coerceIn(BUILD_SIZE_RANGE.start, BUILD_SIZE_RANGE.endInclusive)
                val formatted = LocaleFormatters.formatDecimal(snapped, decimals = decimals)
                val scaleAxis = when (axis) {
                    TransformAxis.X -> ScaleAxis.X
                    TransformAxis.Y -> ScaleAxis.Y
                    TransformAxis.Z -> ScaleAxis.Z
                }
                onSizeAxisChange(scaleAxis, formatted)
            }
        } else {
            null
        },
    )
    if (transformFields.lockSizeAspectRatio) {
        Text(
            text = stringResource(R.string.world_build_studio_size_ratio_locked_hint),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("build_size_lock_ratio_hint"),
        )
    }
}

private data class BuildHistoryUiState(
    val canUndo: Boolean,
    val canRedo: Boolean,
    val nextUndoKind: BuildEditKind?,
    val nextRedoKind: BuildEditKind?,
)

private fun resolveBuildHistoryUiState(
    activeHistory: EditHistoryStack<BuildObjectSnapshot>?,
): BuildHistoryUiState {
    val canUndo = activeHistory?.canUndo == true
    val canRedo = activeHistory?.canRedo == true
    return BuildHistoryUiState(
        canUndo = canUndo,
        canRedo = canRedo,
        nextUndoKind = if (canUndo) activeHistory.current?.kind else null,
        nextRedoKind = activeHistory?.nextRedo?.kind,
    )
}

private fun createBuildStudioTransformFields(
    restoredSnapshot: BuildObjectSnapshot?,
    baselineObject: SimObject?,
    initialEuler: Vec3,
    posSizeDecimals: Int = BuildGridSettings.DEFAULT_DECIMAL_PRECISION,
    rotDecimals: Int = 1,
): BuildStudioTransformFields = BuildStudioTransformFields(
    initialPosition = restoredSnapshot?.position ?: baselineObject?.position ?: Vec3.ZERO,
    initialScale = restoredSnapshot?.scale ?: baselineObject?.scale ?: Vec3(0.5f, 0.5f, 0.5f),
    initialRotation = restoredSnapshot?.rotationEulerDeg ?: initialEuler,
    posSizeDecimals = posSizeDecimals,
    rotDecimals = rotDecimals,
)

private fun initialBuildStudioShapeParams(
    restoredSnapshot: BuildObjectSnapshot?,
    baselineObject: SimObject?,
): PrimParams = restoredSnapshot?.params ?: baselineObject?.params ?: PrimParams()

private fun initialBuildStudioSculpt(
    restoredSnapshot: BuildObjectSnapshot?,
    baselineObject: SimObject?,
): SculptInfo? = if (restoredSnapshot != null) restoredSnapshot.sculpt else baselineObject?.sculpt

internal fun createBuildStudioExtendedFields(
    restoredSnapshot: BuildObjectSnapshot?,
    baselineObject: SimObject?,
    inspectInfo: ObjectInspectInfo?,
): BuildStudioExtendedFields {
    val initialFlags =
        restoredSnapshot?.flags ?: BuildObjectFlagsSnapshot.fromUpdateFlags(baselineObject?.updateFlags ?: 0L)
    val initialSaleType = inspectInfo?.saleType ?: restoredSnapshot?.sale?.saleType ?: 0
    val initialSalePrice = inspectInfo?.salePrice ?: restoredSnapshot?.sale?.salePrice ?: 0
    val initialTexture = restoredSnapshot?.texture ?: BuildTextureSnapshot.from(baselineObject?.textures)
    val initialFeatures =
        restoredSnapshot?.features
            ?: baselineObject?.let { BuildFeaturesSnapshot.from(it) }
            ?: BuildFeaturesSnapshot(null, null, null, ObjectPhysicsData())
    val initialSnapshot =
        restoredSnapshot ?: baselineObject?.let { obj ->
            BuildObjectSnapshot(
                position = obj.position,
                rotationEulerDeg = obj.rotation.toEulerDegrees(),
                scale = obj.scale,
                params = obj.params,
                texture = initialTexture,
                features = initialFeatures,
                flags = initialFlags,
                sale = BuildSaleSnapshot(
                    saleType = initialSaleType,
                    salePrice = initialSalePrice,
                ),
                kind = BuildEditKind.TRANSFORM,
                sculpt = obj.sculpt,
            )
        }
    val initialLegacyMaterial = restoredSnapshot?.legacyMaterial ?: BuildLegacyMaterialSnapshot()
    val initialPbrMaterial = restoredSnapshot?.pbrMaterial ?: BuildPbrMaterialSnapshot.from(baselineObject)
    return BuildStudioExtendedFields(
        initialFlags = initialFlags,
        initialSaleType = initialSaleType,
        initialSalePrice = initialSalePrice,
        initialTexture = initialTexture,
        initialFeatures = initialFeatures,
        initialSnapshot = initialSnapshot,
        initialLegacyMaterial = initialLegacyMaterial,
        initialPbrMaterial = initialPbrMaterial,
    )
}

/**
 * Full Second Life / OpenSim Build Studio panel:
 * - Create / Rez primitives in front of the avatar + Multi-select & Link/Delink
 * - Object transforms (Position, Size, Rotation deg), Quick Permissions, flags, For Sale
 * - Permissions (Group, Everyone, Next Owner) with SL permission mask guardrails
 * - Shape parameters (cuts, hollow, twist, taper, shear, revolutions)
 * - Face Texture & Material parameters (UUID, RGBA tint, repeat U/V, offset U/V, rotation, glow, fullbright)
 * - Contents (Task Inventory: New Script, Add Item, Edit Script, Read Notecard, Remove)
 */
private fun syncBuildTransformFieldsFromSimObject(
    transformFields: BuildStudioTransformFields,
    obj: SimObject,
) {
    val latestEuler = obj.rotation.toEulerDegrees()
    transformFields.px = LocaleFormatters.formatDecimal(obj.position.x, decimals = 3)
    transformFields.py = LocaleFormatters.formatDecimal(obj.position.y, decimals = 3)
    transformFields.pz = LocaleFormatters.formatDecimal(obj.position.z, decimals = 3)
    transformFields.sx = LocaleFormatters.formatDecimal(obj.scale.x, decimals = 3)
    transformFields.sy = LocaleFormatters.formatDecimal(obj.scale.y, decimals = 3)
    transformFields.sz = LocaleFormatters.formatDecimal(obj.scale.z, decimals = 3)
    transformFields.rx = LocaleFormatters.formatDecimal(latestEuler.x, decimals = 1)
    transformFields.ry = LocaleFormatters.formatDecimal(latestEuler.y, decimals = 1)
    transformFields.rz = LocaleFormatters.formatDecimal(latestEuler.z, decimals = 1)
}

@Composable
private fun SyncExternalBuildTransformEffect(
    selectedObjectId: Long?,
    externalTransformSyncRevision: Int,
    resolveObject: (Long) -> SimObject?,
    transformFields: BuildStudioTransformFields,
    batchPositionHistory: BuildBatchPositionHistory,
    onSynced: (Boolean) -> Unit,
) {
    LaunchedEffect(selectedObjectId, externalTransformSyncRevision) {
        if (externalTransformSyncRevision > 0) {
            selectedObjectId?.let(resolveObject)?.let { syncBuildTransformFieldsFromSimObject(transformFields, it) }
            onSynced(batchPositionHistory.canUndo)
        }
    }
}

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
) {
    val session = host.session
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val resources = context.resources
    val scope = rememberCoroutineScope()
    val performHaptic = rememberHapticPerformer()
    val sessionState by session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    val backend = remember(session, disconnectedMsg, host.legacyMaterials, context) {
        LiveSessionBuildBackend(
            session = session,
            disconnectedMessage = disconnectedMsg,
            legacyMaterialFetcher = host.legacyMaterials,
            formatPathfindingError = { err ->
                err.formatLocalizedPathfindingError(
                    context = context,
                    fallbackResId = R.string.settings_estate_pathfinding_linkset_update_failed,
                )
            },
        )
    }
    val (editKindLabels, undoAppliedByKind, redoAppliedByKind) = buildStudioEditKindLabels()
    LocalBuildStudioRecompositionObserver.current?.onRootComposition?.invoke()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()
    val rlvaAllowsRez = remember(rlvaEnabled, rlvaRestrictions) { !rlvaEnabled || session.rlva.canRez() }
    val rlvaAllowsEdit = rememberRlvaAllowsEdit(session, rlvaEnabled, rlvaRestrictions, selectedObject?.localId, selectedObject?.fullId)
    val rlvaAllowsViewNote = remember(rlvaEnabled, rlvaRestrictions) { !rlvaEnabled || session.rlva.canViewNote() }
    val rlvaAllowsViewScript = remember(rlvaEnabled, rlvaRestrictions) { !rlvaEnabled || session.rlva.canViewScript() }

    val assetDisplayNameBuilder = LocalBuildStudioAssetDisplayNameBuilder.current
    val assetDisplayNameCache = remember(session, assetDisplayNameBuilder) {
        BuildStudioAssetDisplayNameCache(assetDisplayNameBuilder)
    }

    val selectedObjectId = selectedObject?.localId
    val initialLiveSelectedObject = remember(session, selectedObject) {
        selectedObject?.let { session.scene.get(it.localId) ?: it }
    }
    val liveSelectedObjectFlow = remember(session, selectedObject) {
        if (selectedObject == null) {
            flowOf<SimObject?>(null)
        } else {
            session.scene.structuralRevision
                .map { session.scene.get(selectedObject.localId) ?: selectedObject }
                .distinctUntilChanged()
        }
    }
    val collectedLiveSelectedObject = liveSelectedObjectFlow
        .collectAsStateWithLifecycle(initialValue = initialLiveSelectedObject)
        .value
    val liveSelectedObject = when {
        selectedObject == null -> null
        collectedLiveSelectedObject?.localId == selectedObject.localId -> collectedLiveSelectedObject
        else -> initialLiveSelectedObject
    }
    val liveSelectedObjectParentId = liveSelectedObject?.parentId
    val isChildPrim = (liveSelectedObjectParentId ?: 0L) != 0L

    val objId = selectedObject?.fullId
    val initialInspectInfo = remember(session, objId) {
        if (objId != null) session.objectProperties.value[objId] else null
    }
    val inspectInfoFlow = remember(session, objId) {
        if (objId == null) {
            flowOf<Pair<UUID?, ObjectInspectInfo?>>(null to null)
        } else {
            session.objectProperties
                .map { objId to it[objId] }
                .distinctUntilChanged()
        }
    }
    val collectedInspectPair = inspectInfoFlow
        .collectAsStateWithLifecycle(initialValue = objId to initialInspectInfo)
        .value
    val inspectInfo = if (collectedInspectPair.first == objId) {
        collectedInspectPair.second
    } else {
        initialInspectInfo
    }
    val isObjectLocked = ObjectPermissionsLogic.isObjectLocked(inspectInfo?.ownerMask ?: 0L)
    val activeGroupId by session.activeGroupId.collectAsStateWithLifecycle()
    val canModifyObject = remember(inspectInfo, session.selfId, activeGroupId, rlvaAllowsEdit) {
        rlvaAllowsEdit && ObjectPermissionsLogic.canModifyObject(inspectInfo, session.selfId, activeGroupId)
    }
    val canMutateContents = rlvaAllowsEdit && canMutateTaskContents(isConnected, inspectInfo, session.selfId, activeGroupId)
    val readOnlyObjectMsg = stringResource(R.string.world_build_studio_features_read_only)
    var showDeleteConfirm by remember(selectedObjectId) { mutableStateOf(false) }
    var showRezStudioPlanWizard by remember { mutableStateOf(false) }
    var showOxpImportWizard by remember { mutableStateOf(false) }
    var showBackupObjectDialog by remember(selectedObjectId) { mutableStateOf(false) }
    val showGroupPickerState = remember(selectedObjectId) { mutableStateOf(false) }
    val showDeedConfirmState = remember(selectedObjectId) { mutableStateOf(false) }
    var showBulkContentPermissions by remember(selectedObjectId) { mutableStateOf(false) }
    val initialHasObjectCostCap = remember(session) {
        !session.capabilities.value["GetObjectCost"].isNullOrBlank()
    }
    val hasObjectCostCapFlow = remember(session) {
        session.capabilities
            .map { !it["GetObjectCost"].isNullOrBlank() }
            .distinctUntilChanged()
    }
    val hasObjectCostCap by hasObjectCostCapFlow.collectAsStateWithLifecycle(initialValue = initialHasObjectCostCap)
    val objectCostController = rememberObjectCostUiController(
        session = session,
        selectionKey = selectedObjectId,
        targetFullId = objId ?: liveSelectedObject?.fullId,
        cachedCost = liveSelectedObject?.costData,
        isConnected = isConnected,
        hasObjectCostCap = hasObjectCostCap,
    )

    val availableTabs =
        if (selectedObject == null) {
            listOf(BuildStudioTab.CREATE)
        } else {
            listOf(
                BuildStudioTab.CREATE,
                BuildStudioTab.OBJECT,
                BuildStudioTab.PERMISSIONS,
                BuildStudioTab.SHAPE,
                BuildStudioTab.TEXTURE,
                BuildStudioTab.CONTENTS,
                BuildStudioTab.FEATURES,
                BuildStudioTab.ALIGN,
            )
        }
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val hasSelectedObject = selectedObject != null
    var lastAppliedInitialTab by remember { mutableStateOf<BuildStudioTab?>(null) }
    var lastHasSelectedObject by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(initialTab, hasSelectedObject) {
        val target = when {
            !hasSelectedObject -> BuildStudioTab.CREATE

            lastAppliedInitialTab != initialTab || lastHasSelectedObject == false ->
                if (initialTab in availableTabs) initialTab else availableTabs.first()

            else -> null
        }
        lastAppliedInitialTab = initialTab
        lastHasSelectedObject = hasSelectedObject
        if (target != null) {
            host.subViews.select(
                app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_BUILD,
                target.name.lowercase(),
            )
        }
    }
    val activeBuildId = subViewSelections[app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_BUILD]
    val activeTab =
        availableTabs.firstOrNull { it.name.equals(activeBuildId, ignoreCase = true) }
            ?: availableTabs.first()
    val tabScrollState = rememberScrollState()
    LaunchedEffect(activeTab) {
        tabScrollState.scrollTo(0)
    }
    var status by remember { mutableStateOf<BuildStudioStatus?>(null) }

    fun setStatus(
        message: String,
        isError: Boolean = false,
    ) {
        status = BuildStudioStatus(message = message, isError = isError)
    }
    LaunchedEffect(externalStatusBanner) {
        externalStatusBanner?.let { (_, extStatus) ->
            status = extStatus
        }
    }
    var activeAssetPicker by remember { mutableStateOf<AssetPickerRequest?>(null) }
    var copiedFace by remember { mutableStateOf<CopiedFaceParameters?>(null) }
    val shapeClipboard by host.buildShapeClipboard.collectAsStateWithLifecycle()
    val unpackProgress by host.unpackProgress.collectAsStateWithLifecycle()
    var localCopyWearError by remember(selectedObjectId) {
        mutableStateOf<String?>(null)
    }
    val copyWearFeedback: AsyncActionFeedback = when (val progress = unpackProgress) {
        is UnpackProgressState.Working -> AsyncActionFeedback.Running(progress.stepLabel.asString())
        is UnpackProgressState.Done -> AsyncActionFeedback.Success(progress.summary.asString())
        is UnpackProgressState.Unconfirmed -> AsyncActionFeedback.Error(progress.reason.asString())
        is UnpackProgressState.Error -> AsyncActionFeedback.Error(progress.reason.asString())
        UnpackProgressState.Idle -> localCopyWearError?.let { AsyncActionFeedback.Error(it) } ?: AsyncActionFeedback.Idle
    }
    val copyingContents = copyWearFeedback is AsyncActionFeedback.Running
    var pendingDeleteItem by remember { mutableStateOf<TaskInventoryItem?>(null) }
    var editingScript by remember { mutableStateOf<TaskInventoryItem?>(null) }
    var readingNotecard by remember(selectedObjectId, objId) { mutableStateOf<TaskInventoryItem?>(null) }
    var notecardBody by remember(selectedObjectId, objId) { mutableStateOf<String?>(null) }
    var notecardEmbeddedItems by remember(selectedObjectId, objId) {
        mutableStateOf<List<NotecardEmbeddedItem>>(emptyList())
    }
    var notecardLoading by remember(selectedObjectId, objId) { mutableStateOf(false) }
    var notecardError by remember(selectedObjectId, objId) { mutableStateOf<String?>(null) }
    val notecardLoadFailedMsg = stringResource(R.string.world_build_studio_notecard_load_failed)
    var notecardReloadNonce by remember(selectedObjectId, objId) { mutableIntStateOf(0) }
    var showAddItemDialog by remember { mutableStateOf(false) }
    var pendingNoCopyAddItem by remember { mutableStateOf<InventoryItem?>(null) }

    LaunchedEffect(objId, readingNotecard?.itemId, notecardReloadNonce) {
        val card = readingNotecard ?: return@LaunchedEffect
        val taskId = objId ?: run {
            notecardLoading = false
            notecardError = resources.getString(R.string.world_build_studio_notecard_object_id_unavailable)
            return@LaunchedEffect
        }
        notecardLoading = true
        notecardError = null
        notecardBody = null
        notecardEmbeddedItems = emptyList()
        try {
            val parsed = session.fetchTaskNotecard(taskId, card.itemId, card.ownerId, card.assetId)
            notecardBody = parsed.bodyText
            notecardEmbeddedItems = parsed.embeddedItems
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            notecardError = if (e is IllegalStateException && !session.rlva.canViewNote()) {
                resources.getString(R.string.core_notice_rlva_viewnote_restricted)
            } else {
                e.message?.takeIf { it.isNotBlank() } ?: notecardLoadFailedMsg
            }
        } finally {
            notecardLoading = false
        }
    }

    val effectiveSelectedIds =
        remember(selectedLocalIds, selectedObjectId) {
            when {
                selectedLocalIds.isNotEmpty() -> selectedLocalIds
                selectedObjectId != null -> listOf(selectedObjectId)
                else -> emptyList()
            }
        }
    val canLink = effectiveSelectedIds.size >= 2
    val rootLocalId = effectiveSelectedIds.lastOrNull() ?: selectedObjectId

    var localCollapsed by rememberSaveable { mutableStateOf(false) }
    val collapsed = collapsedOverride ?: localCollapsed
    val toggleCollapsed: () -> Unit = {
        if (onToggleCollapsedOverride != null) {
            onToggleCollapsedOverride()
        } else {
            localCollapsed = !localCollapsed
        }
    }
    if (!collapsed && selectedObject != null && activeTab.needsAssetDisplayNames()) {
        BuildStudioAssetDisplayNameEffect(
            session = session,
            cache = assetDisplayNameCache,
        )
    }

    val undoState = rememberBuildStudioUndoState(LocalContext.current, host, selectedObjectId)
    val activeHistory = selectedObjectId?.let { id -> undoState.historyByObject.getOrCreate(id) }
    val batchPositionHistory = remember(externalBatchPositionHistory) { externalBatchPositionHistory ?: BuildBatchPositionHistory() }
    var batchHistoryRevision by remember { mutableIntStateOf(0) }
    var lastEditWasBatch by remember { mutableStateOf(false) }
    val baselineObject = liveSelectedObject ?: selectedObject
    val baselineRotation = baselineObject?.rotation
    val initialEuler = remember(selectedObjectId, baselineRotation) {
        baselineRotation?.toEulerDegrees() ?: Vec3.ZERO
    }
    val gridSettings by host.buildGridSettings.collectAsStateWithLifecycle()
    val defaultCreationPermissions by host.defaultCreationPermissions.collectAsStateWithLifecycle()
    val posSizeDecimals = gridSettings.decimalPrecision
    val rotDecimals = if (gridSettings.decimalPrecision == BuildGridSettings.DEFAULT_DECIMAL_PRECISION) {
        1
    } else {
        gridSettings.decimalPrecision
    }
    val restoredSnapshot = remember(selectedObjectId) { activeHistory?.current }
    val transformFields = remember(selectedObjectId) {
        createBuildStudioTransformFields(
            restoredSnapshot = restoredSnapshot,
            baselineObject = baselineObject,
            initialEuler = initialEuler,
            posSizeDecimals = posSizeDecimals,
            rotDecimals = rotDecimals,
        )
    }
    LaunchedEffect(posSizeDecimals, rotDecimals) {
        transformFields.reformatDecimals(posSizeDecimals = posSizeDecimals, rotDecimals = rotDecimals)
    }
    SyncExternalBuildTransformEffect(selectedObjectId, externalTransformSyncRevision, session.scene::get, transformFields, batchPositionHistory) { canUndo ->
        batchHistoryRevision += 1
        if (canUndo) lastEditWasBatch = true
    }
    var shapeParams by remember(selectedObjectId) {
        mutableStateOf(
            initialBuildStudioShapeParams(
                restoredSnapshot = restoredSnapshot,
                baselineObject = baselineObject,
            ),
        )
    }
    var shapeSculpt by remember(selectedObjectId) {
        mutableStateOf(
            initialBuildStudioSculpt(
                restoredSnapshot = restoredSnapshot,
                baselineObject = baselineObject,
            ),
        )
    }
    val extendedFields = remember(selectedObjectId) {
        createBuildStudioExtendedFields(
            restoredSnapshot = restoredSnapshot,
            baselineObject = baselineObject,
            inspectInfo = inspectInfo,
        )
    }
    val inspectSaleType = inspectInfo?.saleType
    val inspectSalePrice = inspectInfo?.salePrice
    LaunchedEffect(selectedObjectId, inspectSaleType, inspectSalePrice) {
        if (inspectInfo != null && activeHistory?.canUndo != true && activeHistory?.canRedo != true) {
            extendedFields.saleType = inspectInfo.saleType
            extendedFields.salePrice = inspectInfo.salePrice.toString()
            extendedFields.lastAppliedSnapshot = extendedFields.lastAppliedSnapshot?.copy(
                sale = BuildSaleSnapshot(
                    saleType = inspectInfo.saleType,
                    salePrice = inspectInfo.salePrice,
                ),
            )
        }
    }
    val historyRevision = extendedFields.historyRevision
    val historyUiState = remember(activeHistory, historyRevision, undoState.hydrationRevision) {
        resolveBuildHistoryUiState(activeHistory)
    }
    val canUndoBuild = historyUiState.canUndo
    val canRedoBuild = historyUiState.canRedo
    val canUndoBatch = remember(batchPositionHistory, batchHistoryRevision) { batchPositionHistory.canUndo }
    val canRedoBatch = remember(batchPositionHistory, batchHistoryRevision) { batchPositionHistory.canRedo }
    val nextUndoKind = historyUiState.nextUndoKind
    val nextRedoKind = historyUiState.nextRedoKind
    val undoRedoUi = resolveBuildUndoRedoUiState(
        resources = resources,
        activeTab = activeTab,
        hasSelectedObject = selectedObject != null,
        canUndoBuild = canUndoBuild,
        canRedoBuild = canRedoBuild,
        canUndoBatch = canUndoBatch,
        canRedoBatch = canRedoBatch,
        lastEditWasBatch = lastEditWasBatch,
        nextUndoKindLabel = nextUndoKind?.let { editKindLabels.getValue(it) },
        nextRedoKindLabel = nextRedoKind?.let { editKindLabels.getValue(it) },
    )
    val pendingDesktopBuildCommand by host.pendingDesktopBuildCommand.collectAsStateWithLifecycle()
    LaunchedEffect(host, undoRedoUi.canUndo, undoRedoUi.canRedo) {
        host.reportBuildUndoRedoAvailability(
            canUndo = undoRedoUi.canUndo,
            canRedo = undoRedoUi.canRedo,
        )
    }
    DisposableEffect(host) {
        onDispose {
            host.reportBuildUndoRedoAvailability(canUndo = false, canRedo = false)
        }
    }

    fun recordEditTransition(
        kind: BuildEditKind,
        beforeTransform: (BuildObjectSnapshot) -> BuildObjectSnapshot = { it },
        afterTransform: (BuildObjectSnapshot) -> BuildObjectSnapshot,
    ) {
        extendedFields.recordTransition(
            history = activeHistory,
            baselineObject = baselineObject,
            initialEuler = initialEuler,
            shapeParams = shapeParams,
            kind = kind,
            sculpt = shapeSculpt,
            beforeTransform = beforeTransform,
            afterTransform = afterTransform,
            onRecorded = { pre, post ->
                if (undoState.isLocalGridSession) {
                    selectedObjectId?.let { id -> undoState.journal.enqueueTransition(scope, id, pre, post) }
                }
            },
        )
        lastEditWasBatch = false
    }

    fun syncPositionFieldsIfSelected(positionsByLocalId: Map<Long, Vec3>) {
        val currentId = selectedObjectId ?: return
        val updatedPos = positionsByLocalId[currentId] ?: return
        transformFields.px = LocaleFormatters.formatDecimal(updatedPos.x, decimals = posSizeDecimals)
        transformFields.py = LocaleFormatters.formatDecimal(updatedPos.y, decimals = posSizeDecimals)
        transformFields.pz = LocaleFormatters.formatDecimal(updatedPos.z, decimals = posSizeDecimals)
    }

    fun applySnapshotToFields(snapshot: BuildObjectSnapshot) {
        transformFields.applySnapshot(
            snapshot = snapshot,
            posSizeDecimals = posSizeDecimals,
            rotDecimals = rotDecimals,
        )
        shapeParams = snapshot.params
        shapeSculpt = snapshot.sculpt
        extendedFields.applyExtended(snapshot)
    }

    fun handleBuildUndo() {
        if (undoRedoUi.preferBatchUndo) {
            replayBuildStudioBatchHistory(
                isRedo = false,
                backend = backend,
                resources = resources,
                batchPositionHistory = batchPositionHistory,
                onReject = { performHaptic(HapticEffect.REJECT) },
                onStatus = { msg, isError -> setStatus(msg, isError = isError) },
                onApplied = { positions ->
                    syncPositionFieldsIfSelected(positions)
                    batchHistoryRevision += 1
                },
            )
            return
        }
        val obj = selectedObject ?: return
        val history = activeHistory ?: return
        if (!history.canUndo) return
        if (!backend.canMutate) {
            performHaptic(HapticEffect.REJECT)
            setStatus(disconnectedMsg, isError = true)
            return
        }
        val leaving = history.current ?: return
        val target = history.undo() ?: return
        if (leaving.kind == BuildEditKind.LEGACY_MATERIAL) {
            scope.launch {
                val ok = replayBuildLegacyMaterialSnapshot(
                    backend = backend,
                    localId = obj.localId,
                    from = leaving,
                    target = target,
                    onDisconnected = {
                        performHaptic(HapticEffect.REJECT)
                        setStatus(it, isError = true)
                    },
                )
                if (ok) {
                    applySnapshotToFields(target)
                    extendedFields.historyRevision += 1
                    setStatus(undoAppliedByKind.getValue(leaving.kind))
                } else {
                    val _ = history.redo()
                }
            }
            return
        }
        if (leaving.kind == BuildEditKind.PBR_MATERIAL) {
            val objectId = obj.fullId
            if (objectId == null) {
                val _ = history.redo()
                performHaptic(HapticEffect.REJECT)
                setStatus(resources.getString(R.string.world_build_studio_status_object_uuid_unavailable), isError = true)
                return
            }
            scope.launch {
                val ok = replayBuildPbrMaterialSnapshot(
                    backend = backend,
                    localId = obj.localId,
                    objectId = objectId,
                    from = leaving,
                    target = target,
                    onDisconnected = {
                        performHaptic(HapticEffect.REJECT)
                        setStatus(it, isError = true)
                    },
                )
                if (ok) {
                    applySnapshotToFields(target)
                    extendedFields.historyRevision += 1
                    setStatus(undoAppliedByKind.getValue(leaving.kind))
                } else {
                    val _ = history.redo()
                }
            }
            return
        }
        if (replayBuildSnapshotToSimulator(
                backend = backend,
                localId = obj.localId,
                replayKind = leaving.kind,
                from = leaving,
                target = target,
                onDisconnected = {
                    performHaptic(HapticEffect.REJECT)
                    setStatus(it, isError = true)
                },
            )
        ) {
            applySnapshotToFields(target)
            extendedFields.historyRevision += 1
            setStatus(undoAppliedByKind.getValue(leaving.kind))
        } else {
            val _ = history.redo()
        }
    }

    fun handleBuildRedo() {
        if (undoRedoUi.preferBatchRedo) {
            replayBuildStudioBatchHistory(
                isRedo = true,
                backend = backend,
                resources = resources,
                batchPositionHistory = batchPositionHistory,
                onReject = { performHaptic(HapticEffect.REJECT) },
                onStatus = { msg, isError -> setStatus(msg, isError = isError) },
                onApplied = { positions ->
                    syncPositionFieldsIfSelected(positions)
                    batchHistoryRevision += 1
                },
            )
            return
        }
        val obj = selectedObject ?: return
        val history = activeHistory ?: return
        if (!history.canRedo) return
        if (!backend.canMutate) {
            performHaptic(HapticEffect.REJECT)
            setStatus(disconnectedMsg, isError = true)
            return
        }
        val from = history.current ?: return
        val target = history.redo() ?: return
        if (target.kind == BuildEditKind.LEGACY_MATERIAL) {
            scope.launch {
                val ok = replayBuildLegacyMaterialSnapshot(
                    backend = backend,
                    localId = obj.localId,
                    from = from,
                    target = target,
                    onDisconnected = {
                        performHaptic(HapticEffect.REJECT)
                        setStatus(it, isError = true)
                    },
                )
                if (ok) {
                    applySnapshotToFields(target)
                    extendedFields.historyRevision += 1
                    setStatus(redoAppliedByKind.getValue(target.kind))
                } else {
                    val _ = history.undo()
                }
            }
            return
        }
        if (target.kind == BuildEditKind.PBR_MATERIAL) {
            val objectId = obj.fullId
            if (objectId == null) {
                val _ = history.undo()
                performHaptic(HapticEffect.REJECT)
                setStatus(resources.getString(R.string.world_build_studio_status_object_uuid_unavailable), isError = true)
                return
            }
            scope.launch {
                val ok = replayBuildPbrMaterialSnapshot(
                    backend = backend,
                    localId = obj.localId,
                    objectId = objectId,
                    from = from,
                    target = target,
                    onDisconnected = {
                        performHaptic(HapticEffect.REJECT)
                        setStatus(it, isError = true)
                    },
                )
                if (ok) {
                    applySnapshotToFields(target)
                    extendedFields.historyRevision += 1
                    setStatus(redoAppliedByKind.getValue(target.kind))
                } else {
                    val _ = history.undo()
                }
            }
            return
        }
        if (replayBuildSnapshotToSimulator(
                backend = backend,
                localId = obj.localId,
                replayKind = target.kind,
                from = from,
                target = target,
                onDisconnected = {
                    performHaptic(HapticEffect.REJECT)
                    setStatus(it, isError = true)
                },
            )
        ) {
            applySnapshotToFields(target)
            extendedFields.historyRevision += 1
            setStatus(redoAppliedByKind.getValue(target.kind))
        } else {
            val _ = history.undo()
        }
    }

    LaunchedEffect(pendingDesktopBuildCommand) {
        val req = pendingDesktopBuildCommand ?: return@LaunchedEffect
        when (req.command) {
            DesktopBuildCommand.UNDO -> {
                if (undoRedoUi.canUndo) {
                    handleBuildUndo()
                }
                host.consumeDesktopBuildCommand(req.requestId)
            }

            DesktopBuildCommand.REDO -> {
                if (undoRedoUi.canRedo) {
                    handleBuildRedo()
                }
                host.consumeDesktopBuildCommand(req.requestId)
            }

            else -> Unit
        }
    }

    var hasBufferedObjectMetadataEdits by remember(selectedObjectId) { mutableStateOf(false) }
    var showDiscardConfirm by remember { mutableStateOf(false) }
    val committedTransformSnapshot = extendedFields.lastAppliedSnapshot
    val hasBufferedTransformEdits = selectedObject != null && hasBufferedBuildTransformEdits(
        fields = transformFields,
        baselinePosition = committedTransformSnapshot?.position ?: baselineObject?.position ?: Vec3.ZERO,
        baselineScale = committedTransformSnapshot?.scale ?: baselineObject?.scale ?: Vec3(0.5f, 0.5f, 0.5f),
        baselineRotationEulerDeg = committedTransformSnapshot?.rotationEulerDeg ?: initialEuler,
        posSizeDecimals = posSizeDecimals,
        rotDecimals = rotDecimals,
    )
    val hasUnsavedEdits = selectedObject != null && (hasBufferedObjectMetadataEdits || hasBufferedTransformEdits)
    val canDismissNow: () -> Boolean = {
        if (hasUnsavedEdits) {
            showDiscardConfirm = true
            false
        } else {
            true
        }
    }
    val requestClose: () -> Unit = {
        if (canDismissNow()) {
            onClose()
        }
    }
    RegisterDockedToolDismissGuard(canDismissNow)

    ThemedToolPanel(
        title =
        if (selectedObject ==
            null
        ) {
            stringResource(R.string.world_build_studio_title)
        } else {
            inspectInfo?.name?.ifBlank { null }
                ?: stringResource(R.string.world_build_studio_prim_number, selectedObject.localId)
        },
        subtitle =
        if (liveSelectedObject == null) {
            stringResource(R.string.world_build_studio_create_rez_subtitle)
        } else {
            val formattedX = LocaleFormatters.formatDecimal(liveSelectedObject.position.x, decimals = 1)
            val formattedY = LocaleFormatters.formatDecimal(liveSelectedObject.position.y, decimals = 1)
            val formattedZ = LocaleFormatters.formatDecimal(liveSelectedObject.position.z, decimals = 1)
            if (isChildPrim) {
                stringResource(
                    R.string.world_build_studio_local_offset_subtitle,
                    formattedX,
                    formattedY,
                    formattedZ,
                )
            } else {
                stringResource(
                    R.string.world_build_studio_region_pos_subtitle,
                    formattedX,
                    formattedY,
                    formattedZ,
                )
            }
        },
        accentColor = cs.primary,
        onClose = requestClose,
        showBody = !collapsed,
        headerActions = {
            if (hasUnsavedEdits) {
                StudioUnsavedEditsBadge(testTag = "build_studio_unsaved_indicator")
            }
            ThemedToolPanelCollapseButton(
                collapsed = collapsed,
                onToggle = toggleCollapsed,
                testTag = "build_studio_collapse_toggle",
            )
        },
        scrollableBody = false,
        embeddedInSheet = embeddedInSheet,
        applyReadingMeasure = false,
        modifier = modifier.testTag("build_studio_sheet"),
    ) {
        if (!isConnected) {
            SimulatorReconnectingBanner(testTag = "build_reconnecting_banner")
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("build_studio_tab_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (availableTabs.size > 1) {
                val entries =
                    availableTabs.mapIndexed { idx, tab ->
                        val tabLabel =
                            when (tab) {
                                BuildStudioTab.CREATE -> stringResource(R.string.world_build_studio_tab_create)
                                BuildStudioTab.OBJECT -> stringResource(R.string.world_build_studio_tab_object)
                                BuildStudioTab.PERMISSIONS -> stringResource(R.string.world_build_studio_tab_perms)
                                BuildStudioTab.SHAPE -> stringResource(R.string.world_build_studio_tab_shape)
                                BuildStudioTab.TEXTURE -> stringResource(R.string.world_build_studio_tab_texture)
                                BuildStudioTab.CONTENTS -> stringResource(R.string.world_build_studio_tab_contents)
                                BuildStudioTab.FEATURES -> stringResource(R.string.world_build_studio_tab_features)
                                BuildStudioTab.ALIGN -> stringResource(R.string.world_build_studio_tab_align)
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
                    selectedId = activeTab.name.lowercase(),
                    onSelect = { id ->
                        host.subViews.select(app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_BUILD, id)
                        availableTabs.firstOrNull { it.name.equals(id, ignoreCase = true) }?.let(onSelectTab)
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
                canUndo = undoRedoUi.canUndo,
                canRedo = undoRedoUi.canRedo,
                onUndo = ::handleBuildUndo,
                onRedo = ::handleBuildRedo,
                undoTestTag = "build_studio_undo_button",
                redoTestTag = "build_studio_redo_button",
                undoContentDescription = undoRedoUi.undoContentDesc,
                redoContentDescription = undoRedoUi.redoContentDesc,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(tabScrollState)
                .testTag("build_studio_tab_body"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            // Adaptive multi-select / Link & Delink action bar
            if (selectedObject != null || multiSelectEnabled || effectiveSelectedIds.isNotEmpty()) {
                val densityTokens = LocalLinkpointLook.current.densityTokens
                val summaryText =
                    if (rootLocalId != null) {
                        val count = effectiveSelectedIds.size.coerceAtLeast(1)
                        pluralStringResource(
                            R.plurals.world_build_studio_selection_summary,
                            count,
                            count,
                            rootLocalId,
                        )
                    } else {
                        stringResource(R.string.world_build_studio_multi_select)
                    }
                val loadedCost =
                    (objectCostController.state as? ResourceLoadState.Loaded)?.data
                        ?: liveSelectedObject?.costData
                val landImpactLabel = stringResource(
                    R.string.world_object_weights_land_impact_short,
                    loadedCost?.landImpact?.toString() ?: "—",
                )
                ThemedSelectionActionBar(
                    role = ThemedSurfaceRole.TILE,
                    containerColor = cs.surfaceContainerLow,
                    modifier = Modifier.testTag("build_multiselect_bar"),
                    summary = {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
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
                                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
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
                                        onClick = objectCostController::toggleDetails,
                                        variant = ThemedButtonVariant.TEXT,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("build_weights_more_info"),
                                    ) {
                                        Text(
                                            stringResource(
                                                if (objectCostController.showDetails) {
                                                    R.string.world_object_weights_less_info
                                                } else {
                                                    R.string.world_object_weights_more_info
                                                },
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    },
                    actions = {
                        if (canLink) {
                            ThemedButton(
                                onClick = {
                                    host.subViews.select(
                                        app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_BUILD,
                                        BuildStudioTab.ALIGN.name.lowercase(),
                                    )
                                    onSelectTab(BuildStudioTab.ALIGN)
                                },
                                variant = ThemedButtonVariant.TONAL,
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_bar_align"),
                            ) {
                                Text(stringResource(R.string.world_build_studio_tab_align))
                            }
                        }
                        ThemedButton(
                            enabled = isConnected && canLink && rlvaAllowsEdit,
                            onClick = {
                                if (backend.linkObjects(effectiveSelectedIds) { setStatus(it, isError = true) }) {
                                    onLinkSelected()
                                    setStatus(
                                        resources.getQuantityString(
                                            R.plurals.world_build_studio_linked_prims,
                                            effectiveSelectedIds.size,
                                            effectiveSelectedIds.size,
                                            rootLocalId ?: 0L,
                                        ),
                                    )
                                }
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_bar_link"),
                        ) {
                            Text(stringResource(R.string.world_build_studio_link))
                        }
                        ThemedButton(
                            enabled = isConnected && selectedObject != null && rlvaAllowsEdit,
                            onClick = {
                                val ids =
                                    if (effectiveSelectedIds.isNotEmpty()) {
                                        effectiveSelectedIds
                                    } else {
                                        listOfNotNull(
                                            selectedObject?.localId,
                                        )
                                    }
                                if (ids.isNotEmpty()) {
                                    if (backend.delinkObjects(ids) { setStatus(it, isError = true) }) {
                                        setStatus(resources.getString(R.string.world_build_studio_status_delink_requested))
                                    }
                                }
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_bar_delink"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Text(stringResource(R.string.world_build_studio_delink))
                        }
                        if (selectedObject != null) {
                            ThemedButton(
                                enabled = isConnected,
                                onClick = { showBackupObjectDialog = true },
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("build_bar_backup_object"),
                            ) {
                                Text(stringResource(R.string.world_action_backup_object_chip))
                            }
                        }
                    },
                )
                if (selectedObject != null && objectCostController.showDetails) {
                    ObjectWeightsBreakdownCard(
                        state = objectCostController.state,
                        onRefresh = objectCostController.refresh,
                        cardTestTag = "build_weights_breakdown_card",
                        refreshTestTag = "build_weights_refresh",
                    )
                }
            }

            // Compact Edit linked toggle and Previous/Next part stepper for multi-prim linksets
            if (liveSelectedObject != null) {
                BuildStudioEditLinkedBarHost(
                    session = session,
                    liveSelectedObject = liveSelectedObject,
                    editLinkedEnabled = editLinkedEnabled,
                    onToggleEditLinked = onToggleEditLinked,
                    onSelectObject = onSelectObject,
                )
            }
            if (selectedObject != null && !rlvaAllowsEdit) BuildStudioRlvaEditBlockedBanner()
            val foliageSelection = remember { FoliageRezzerSelectionState() }
            when (activeTab) {
                BuildStudioTab.CREATE -> {
                    BuildStudioCreateTabHost(
                        backend = backend,
                        selectedObject = selectedObject,
                        rlvaAllowsRez = rlvaAllowsRez,
                        rlvaAllowsEdit = rlvaAllowsEdit,
                        multiSelectEnabled = multiSelectEnabled,
                        canLink = canLink,
                        effectiveSelectedIds = effectiveSelectedIds,
                        rootLocalId = rootLocalId,
                        onToggleMultiSelect = onToggleMultiSelect,
                        onClearMultiSelect = onClearMultiSelect,
                        onLinkSelected = onLinkSelected,
                        onRequestDelete = { showDeleteConfirm = true },
                        onOpenRezStudioPlan = { showRezStudioPlanWizard = true },
                        onOpenImportOxp = { showOxpImportWizard = true },
                        gridSettings = gridSettings,
                        onUpdateGridSettings = host::updateBuildGridSettings,
                        defaultCreationPermissions = defaultCreationPermissions,
                        onUpdateDefaultCreationPermissions = host::updateDefaultCreationPermissions,
                        foliageSelection = foliageSelection,
                        selectionModes = selectionModes,
                        onStatus = ::setStatus,
                    )
                }

                BuildStudioTab.OBJECT -> {
                    if (selectedObject != null) {
                        BuildStudioObjectTabHost(
                            session = session,
                            backend = backend,
                            selectedObject = selectedObject,
                            liveSelectedObject = liveSelectedObject,
                            effectiveSelectedIds = effectiveSelectedIds,
                            inspectInfo = inspectInfo,
                            gridSettings = gridSettings,
                            posSizeDecimals = posSizeDecimals,
                            rotDecimals = rotDecimals,
                            isChildPrim = isChildPrim,
                            isObjectLocked = isObjectLocked,
                            transformFields = transformFields,
                            extendedFields = extendedFields,
                            onSelectTab = onSelectTab,
                            onRecordEditTransition = ::recordEditTransition,
                            onStatus = ::setStatus,
                            host = host,
                            rlvaAllowsEdit = rlvaAllowsEdit,
                            onBufferedMetadataDirtyChange = { hasBufferedObjectMetadataEdits = it },
                        )
                    }
                }

                BuildStudioTab.PERMISSIONS -> {
                    if (selectedObject != null) {
                        BuildStudioPermissionsTabHost(
                            session = session,
                            backend = backend,
                            selectedObject = selectedObject,
                            inspectInfo = inspectInfo,
                            isConnected = isConnected && rlvaAllowsEdit,
                            onOpenGroupPicker = { showGroupPickerState.value = true },
                            onOpenDeedConfirm = { showDeedConfirmState.value = true },
                            onOpenBulkContentPermissions = { showBulkContentPermissions = true },
                            onStatus = ::setStatus,
                        )
                    }
                }

                BuildStudioTab.SHAPE -> {
                    if (selectedObject != null) {
                        BuildStudioShapeTabHost(
                            backend = backend,
                            selectedObject = liveSelectedObject ?: selectedObject,
                            shapeParams = shapeParams,
                            onShapeParamsChange = { shapeParams = it },
                            sculptInfo = shapeSculpt,
                            onSculptInfoChange = { shapeSculpt = it },
                            shapeClipboard = shapeClipboard,
                            onShapeClipboardChange = { host.buildShapeClipboard.value = it },
                            canModifyObject = canModifyObject,
                            readOnlyMsg = readOnlyObjectMsg,
                            assetDisplayNameCache = assetDisplayNameCache,
                            historyRevision = historyRevision,
                            onOpenAssetPicker = { assetType, title, onPicked ->
                                activeAssetPicker = AssetPickerRequest(assetType, title, onPicked)
                            },
                            onRecordShapeEdit = { nextParams, nextSculpt ->
                                recordEditTransition(BuildEditKind.SHAPE) { base ->
                                    base.copy(params = nextParams, sculpt = nextSculpt)
                                }
                            },
                            onStatus = ::setStatus,
                            host = host,
                        )
                    }
                }

                BuildStudioTab.TEXTURE -> if (selectedObject != null) {
                    BuildStudioTextureTabHost(
                        session = session,
                        backend = backend,
                        swatchSession = host.liveBuildStudioSwatches(),
                        selectedObject = selectedObject,
                        effectiveSelectedIds = effectiveSelectedIds,
                        isTextureTabActive = activeTab == BuildStudioTab.TEXTURE,
                        initialFaceIndex = initialFaceIndex,
                        extendedFields = extendedFields,
                        historyRevision = historyRevision,
                        copiedFace = copiedFace,
                        onCopiedFaceChange = { copiedFace = it },
                        assetDisplayNameCache = assetDisplayNameCache,
                        canModifyObject = canModifyObject,
                        readOnlyMsg = readOnlyObjectMsg,
                        onOpenAssetPicker = { assetType, title, onPicked ->
                            activeAssetPicker = AssetPickerRequest(assetType, title, onPicked)
                        },
                        onRecordTextureEdit = { prevTex, nextTex ->
                            recordEditTransition(
                                kind = BuildEditKind.TEXTURE,
                                beforeTransform = { it.copy(texture = prevTex) },
                                afterTransform = { it.copy(texture = nextTex) },
                            )
                        },
                        onRecordLegacyMaterialEdit = { prevTex, nextTex, prevMat, nextMat ->
                            recordEditTransition(
                                kind = BuildEditKind.LEGACY_MATERIAL,
                                beforeTransform = { it.copy(texture = prevTex, legacyMaterial = prevMat) },
                                afterTransform = { it.copy(texture = nextTex, legacyMaterial = nextMat) },
                            )
                        },
                        onRecordPbrMaterialEdit = { prevTex, nextTex, prevLegacy, nextLegacy, prevPbr, nextPbr ->
                            recordEditTransition(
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
                        onStatus = { msg, isError -> setStatus(msg, isError) },
                        onClose = onClose,
                        materialEnv = rememberLiveBuildMaterialEnvironment(host),
                        colorSampler = rememberBuildStudioColorSamplerState(
                            onCaptureViewportBitmap = onCaptureViewportBitmap,
                            onStatus = { msg, isError -> setStatus(msg, isError) },
                            host = host,
                        ),
                    )
                }

                BuildStudioTab.FEATURES -> {
                    if (selectedObject != null) {
                        val baseObj = liveSelectedObject ?: selectedObject
                        val currentFeatures = extendedFields.featuresSnapshot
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
                            backend = backend,
                            selectedObject = effectiveFeaturesObject,
                            inspectInfo = inspectInfo,
                            assetDisplayNameCache = assetDisplayNameCache,
                            rlvaAllowsEdit = rlvaAllowsEdit,
                            onOpenAssetPicker = { assetType, title, onPicked ->
                                activeAssetPicker = AssetPickerRequest(assetType, title, onPicked)
                            },
                            onStatus = { msg, isError -> setStatus(msg, isError) },
                            host = host,
                            onRecordFeatureEdit = { beforeFeatures, afterFeatures ->
                                extendedFields.featuresSnapshot = afterFeatures
                                recordEditTransition(
                                    kind = BuildEditKind.FEATURES,
                                    beforeTransform = { it.copy(features = beforeFeatures) },
                                    afterTransform = { it.copy(features = afterFeatures) },
                                )
                            },
                            colorSampler = rememberBuildStudioColorSamplerState(
                                onCaptureViewportBitmap = onCaptureViewportBitmap,
                                onStatus = { msg, isError -> setStatus(msg, isError) },
                                host = host,
                            ),
                        )
                    }
                }

                BuildStudioTab.CONTENTS -> {
                    if (selectedObject != null) {
                        BuildStudioContentsTabHost(
                            host = host,
                            backend = backend,
                            selectedObject = selectedObject,
                            inspectInfo = inspectInfo,
                            isConnected = isConnected,
                            rlvaAllowsEdit = rlvaAllowsEdit,
                            rlvaAllowsViewNote = rlvaAllowsViewNote,
                            rlvaAllowsViewScript = rlvaAllowsViewScript,
                            copyingContents = copyingContents,
                            copyWearFeedback = copyWearFeedback,
                            onClearCopyWearError = { localCopyWearError = null },
                            onCopyWearError = { localCopyWearError = it },
                            onShowAddItemDialog = { showAddItemDialog = true },
                            onEditScript = { if (!rlvaAllowsViewScript) setStatus(resources.getString(R.string.core_notice_rlva_viewscript_restricted), isError = true) else editingScript = it },
                            onViewNotecard = { if (!rlvaAllowsViewNote) setStatus(resources.getString(R.string.core_notice_rlva_viewnote_restricted), isError = true) else readingNotecard = it },
                            onRequestDeleteItem = { pendingDeleteItem = it },
                            onOpenBulkContentPermissions = { showBulkContentPermissions = true },
                            onStatus = { msg, isError -> setStatus(msg, isError) },
                        )
                    }
                }

                BuildStudioTab.ALIGN -> {
                    BuildStudioAlignTabHost(
                        session = session,
                        effectiveSelectedIds = effectiveSelectedIds,
                        rootLocalId = rootLocalId,
                        isConnected = isConnected && rlvaAllowsEdit,
                        onExecuteAlign = { mode, axis, edge, anchorToRoot ->
                            executeBuildStudioAlign(
                                backend = backend,
                                resources = resources,
                                effectiveSelectedIds = effectiveSelectedIds,
                                mode = mode,
                                axis = axis,
                                edge = edge,
                                anchorToRoot = anchorToRoot,
                                batchPositionHistory = batchPositionHistory,
                                onReject = { performHaptic(HapticEffect.REJECT) },
                                onStatus = { msg, isError -> setStatus(msg, isError = isError) },
                                onBatchApplied = { afterMap ->
                                    batchHistoryRevision += 1
                                    lastEditWasBatch = true
                                    syncPositionFieldsIfSelected(afterMap)
                                },
                            )
                        },
                    )
                }
            }
        }

        status?.let { currentStatus ->
            BuildStudioStatusBanner(status = currentStatus)
        }
    }

    if (showDeleteConfirm && selectedObject != null) {
        val objectLabel = inspectInfo?.name?.takeIf { it.isNotBlank() }
            ?: stringResource(R.string.world_object_fallback_name, selectedObject.localId)
        ConfirmDestructiveDialog(
            title = stringResource(
                if (isObjectLocked) {
                    R.string.world_confirm_delete_locked_object_title
                } else {
                    R.string.world_confirm_delete_object_title
                },
            ),
            message = stringResource(
                if (isObjectLocked) {
                    R.string.world_confirm_delete_locked_object_message
                } else {
                    R.string.world_confirm_delete_object_message
                },
                objectLabel,
            ),
            confirmLabel = stringResource(R.string.world_confirm_delete_action),
            onConfirm = {
                showDeleteConfirm = false
                if (backend.deleteObject(selectedObject.localId) { setStatus(it, isError = true) }) {
                    onClose()
                }
            },
            onDismiss = { showDeleteConfirm = false },
            confirmTestTag = "build_delete_confirm",
        )
    }

    if (showDiscardConfirm) {
        ConfirmDestructiveDialog(
            title = stringResource(R.string.world_studio_discard_edits_title),
            message = stringResource(R.string.world_build_studio_discard_body),
            confirmLabel = stringResource(R.string.world_lsl_script_editor_discard_confirm),
            dismissLabel = stringResource(R.string.world_lsl_script_editor_discard_keep),
            onConfirm = {
                showDiscardConfirm = false
                onClose()
            },
            onDismiss = { showDiscardConfirm = false },
            confirmTestTag = "build_studio_discard_confirm",
            dismissTestTag = "build_studio_discard_cancel",
        )
    }

    if (showRezStudioPlanWizard) {
        RezStudioPlanWizardDialog(
            session = session,
            rlvaAllowsRez = rlvaAllowsRez,
            onDismiss = { showRezStudioPlanWizard = false },
            onStatus = ::setStatus,
            manifestStore = host.studioBuildSyncManifestStore,
            accountScope = host.activeAccountKey(),
            outboxStore = host.offlineOutboxStore,
            onQueueOfflineBuild = { project, writeArchive, uploadAssets, approvedFee ->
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
                    writeArchive = writeArchive,
                )
            },
            deviceTierDefaults = host.prefs.deviceTierDefaults,
            oxpBackupTrimEvent = host.oxpBackupTrimEvent,
        )
    }

    if (showOxpImportWizard) {
        OxpImportWizardDialog(
            session = session,
            rlvaAllowsRez = rlvaAllowsRez,
            onDismiss = { showOxpImportWizard = false },
            onStatus = ::setStatus,
            deviceTierDefaults = host.prefs.deviceTierDefaults,
            trimMemoryEvent = host.oxpBackupTrimEvent,
        )
    }

    val backupTarget = selectedObject
    if (showBackupObjectDialog && backupTarget != null) {
        ObjectBackupExportDialog(
            session = session,
            targetLocalId = backupTarget.localId,
            fallbackName = inspectInfo?.name?.takeIf { it.isNotBlank() } ?: "#${backupTarget.localId}",
            onDismiss = { showBackupObjectDialog = false },
            onStatus = ::setStatus,
            deviceTierDefaults = host.prefs.deviceTierDefaults,
        )
    }

    if (selectedObject != null && (showGroupPickerState.value || showDeedConfirmState.value)) {
        BuildStudioGroupDeedDialogsHost(
            session = session,
            backend = backend,
            selectedObject = selectedObject,
            inspectInfo = inspectInfo,
            showGroupPickerState = showGroupPickerState,
            showDeedConfirmState = showDeedConfirmState,
            onStatus = ::setStatus,
        )
    }

    val pickerReq = activeAssetPicker
    if (pickerReq != null) {
        InventoryAssetPickerSheet(
            host = host,
            assetType = pickerReq.assetType,
            title = pickerReq.title,
            onSelect = pickerReq.onPicked,
            onDismiss = { activeAssetPicker = null },
        )
    }

    val deleteTarget = pendingDeleteItem
    if (deleteTarget != null && selectedObject != null && objId != null) {
        ThemedDialog(
            title = stringResource(R.string.world_build_studio_remove_from_object_title),
            onDismissRequest = { pendingDeleteItem = null },
            dismissButton = {
                ThemedButton(
                    onClick = { pendingDeleteItem = null },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(stringResource(R.string.world_build_studio_close))
                }
            },
            confirmButton = {
                ThemedButton(
                    enabled = canMutateContents,
                    onClick = {
                        if (!canModifyObject) {
                            setStatus(readOnlyObjectMsg, isError = true)
                        } else {
                            if (backend.removeTaskInventoryItem(selectedObject.localId, objId, deleteTarget.itemId) {
                                    setStatus(it, isError = true)
                                }
                            ) {
                                setStatus(resources.getString(R.string.world_build_studio_status_removed_item, deleteTarget.name))
                            }
                        }
                        pendingDeleteItem = null
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("contents_delete_confirm"),
                ) {
                    Text(stringResource(R.string.shell_more_remove))
                }
            },
        ) {
            Text(stringResource(R.string.world_build_studio_remove_from_object_body, deleteTarget.name))
        }
    }

    val openScript = editingScript
    if (openScript != null && objId != null) {
        LslScriptEditorDialog(
            host = host,
            objectId = objId,
            scriptItem = openScript,
            canModify = ObjectPermissionsLogic.canModifyTaskItem(
                inspectInfo = inspectInfo,
                item = openScript,
                agentId = session.selfId,
                activeGroupId = activeGroupId,
            ),
            canControlScript = ObjectPermissionsLogic.canControlTaskScripts(
                inspectInfo = inspectInfo,
                agentId = session.selfId,
                activeGroupId = activeGroupId,
            ),
            onDismiss = { editingScript = null },
        )
    }

    val openNotecard = readingNotecard
    if (openNotecard != null && objId != null) {
        NotecardReaderBottomSheet(
            notecardKey = Triple(objId, openNotecard.itemId, notecardReloadNonce),
            title = openNotecard.name,
            loading = notecardLoading,
            error = notecardError,
            body = notecardBody,
            embeddedItems = notecardEmbeddedItems,
            canEdit = false,
            onDismiss = { readingNotecard = null },
            onRetryLoad = { notecardReloadNonce++ },
            onEdit = {},
            onTeleportSlurl = { dest ->
                readingNotecard = null
                host.pendingTeleportPrompt.value = dest
            },
            onCopyItem = { embeddedItem ->
                val _ = session.copyInventoryFromNotecardAsync(
                    notecardItemId = openNotecard.itemId,
                    embeddedItem = embeddedItem,
                    objectId = objId,
                )
            },
        )
    }

    if (showAddItemDialog && selectedObject != null) {
        BuildStudioAddItemDialogHost(
            host = host,
            backend = backend,
            selectedObject = selectedObject,
            inspectInfo = inspectInfo,
            canMutateContents = canMutateContents,
            canModifyObject = canModifyObject,
            readOnlyObjectMsg = readOnlyObjectMsg,
            onDismiss = { showAddItemDialog = false },
            onRequestNoCopyMove = { invItem ->
                pendingNoCopyAddItem = invItem
                showAddItemDialog = false
            },
            onStatus = ::setStatus,
        )
    }

    val noCopyTarget = pendingNoCopyAddItem
    if (noCopyTarget != null && selectedObject != null) {
        ThemedDialog(
            title = stringResource(R.string.world_build_studio_move_no_copy_title),
            onDismissRequest = { pendingNoCopyAddItem = null },
            dismissButton = {
                ThemedButton(
                    onClick = { pendingNoCopyAddItem = null },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(stringResource(R.string.world_build_studio_close))
                }
            },
            confirmButton = {
                ThemedButton(
                    enabled = canMutateContents,
                    onClick = {
                        if (!canModifyObject) {
                            setStatus(readOnlyObjectMsg, isError = true)
                        } else {
                            if (backend.copyInventoryToTask(selectedObject.localId, noCopyTarget) {
                                    setStatus(it, isError = true)
                                }
                            ) {
                                setStatus(resources.getString(R.string.world_build_studio_status_moved_item, noCopyTarget.name))
                            }
                        }
                        pendingNoCopyAddItem = null
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("contents_move_no_copy_confirm"),
                ) {
                    Text(stringResource(R.string.world_build_studio_move_no_copy_confirm))
                }
            },
        ) {
            Text(stringResource(R.string.world_build_studio_move_no_copy_body, noCopyTarget.name))
        }
    }
    if (showBulkContentPermissions && selectedObject != null) {
        BuildStudioScopedBulkContentPermissionsHost(
            session = session,
            backend = backend,
            selectedObject = selectedObject,
            liveSelectedObject = liveSelectedObject,
            inspectInfo = inspectInfo,
            canMutate = canMutateContents && backend.isLiveSession,
            readOnlyMessage = if (!isConnected) stringResource(R.string.shell_reconnecting_action_unavailable) else readOnlyObjectMsg,
            onDismiss = { showBulkContentPermissions = false },
            onStatus = ::setStatus,
        )
    }
}

internal data class BuildStudioRecompositionObserver(
    val onRootComposition: () -> Unit = {},
    val onActiveTabComposition: (BuildStudioTab) -> Unit = {},
)

internal val LocalBuildStudioRecompositionObserver = staticCompositionLocalOf<BuildStudioRecompositionObserver?> { null }

internal val LocalBuildStudioAssetDisplayNameBuilder =
    staticCompositionLocalOf<suspend (InventoryState) -> Map<UUID, String>> {
        { state ->
            BuildStudioTextureLogic.buildAssetDisplayNameMapOffMainThread(
                state = state,
                dispatcher = Dispatchers.Default,
            )
        }
    }

internal fun BuildStudioTab.needsAssetDisplayNames(): Boolean = this == BuildStudioTab.SHAPE || this == BuildStudioTab.TEXTURE || this == BuildStudioTab.FEATURES

internal class BuildStudioAssetDisplayNameCache(
    private val buildMap: suspend (InventoryState) -> Map<UUID, String> = { state ->
        BuildStudioTextureLogic.buildAssetDisplayNameMapOffMainThread(
            state = state,
            dispatcher = Dispatchers.Default,
        )
    },
) {
    private var cachedState: InventoryState? = null
    private var hasLoaded: Boolean = false
    var assetDisplayNames: Map<UUID, String> by mutableStateOf(emptyMap())
        private set

    suspend fun syncFromInventory(
        inventoryFlow: StateFlow<InventoryState>,
        isCrawlingProvider: () -> Boolean,
    ) {
        inventoryFlow.collectLatest { state ->
            if (hasLoaded && (cachedState === state || cachedState == state)) {
                return@collectLatest
            }
            val debounceMs = InventoryActionLogic.queryCoalescingDelayMs(
                queryChanged = false,
                isCrawling = isCrawlingProvider(),
                hasPreviousResult = hasLoaded,
            )
            if (debounceMs > 0L) {
                delay(debounceMs)
            }
            val built = buildMap(state)
            cachedState = state
            assetDisplayNames = built
            hasLoaded = true
        }
    }
}

@Composable
private fun BuildStudioAssetDisplayNameEffect(
    session: ViewerSession,
    cache: BuildStudioAssetDisplayNameCache,
) {
    LaunchedEffect(session, cache) {
        cache.syncFromInventory(
            inventoryFlow = session.inventory,
            isCrawlingProvider = { session.inventoryCrawlProgress.value.isCrawling },
        )
    }
}

@Composable
private fun rememberScopedLinksetMembers(
    session: ViewerSession,
    liveSelectedObject: SimObject?,
): List<SimObject> {
    val liveSelectedObjectId = liveSelectedObject?.localId
    val liveSelectedObjectParentId = liveSelectedObject?.parentId
    val initialMembers = remember(session, liveSelectedObjectId, liveSelectedObjectParentId) {
        if (liveSelectedObject == null) {
            emptyList()
        } else {
            session.scene.linksetMembers(liveSelectedObject)
        }
    }
    val membersFlow = remember(session, liveSelectedObjectId, liveSelectedObjectParentId) {
        if (liveSelectedObject == null) {
            flowOf<Pair<Long?, List<SimObject>>>(null to emptyList())
        } else {
            session.scene.structuralRevision
                .map {
                    val current = session.scene.get(liveSelectedObject.localId) ?: liveSelectedObject
                    liveSelectedObject.localId to session.scene.linksetMembers(current)
                }
                .distinctUntilChanged()
        }
    }
    val collected = membersFlow
        .collectAsStateWithLifecycle(initialValue = liveSelectedObjectId to initialMembers)
        .value
    return if (collected.first == liveSelectedObjectId) {
        collected.second
    } else {
        initialMembers
    }
}

@Composable
private fun BuildStudioEditLinkedBarHost(
    session: ViewerSession,
    liveSelectedObject: SimObject,
    editLinkedEnabled: Boolean,
    onToggleEditLinked: (Boolean) -> Unit,
    onSelectObject: (SimObject) -> Unit,
) {
    val linksetMembers = rememberScopedLinksetMembers(session, liveSelectedObject)
    if (linksetMembers.size >= 2) {
        BuildStudioEditLinkedBar(
            liveSelectedObject = liveSelectedObject,
            linksetMembers = linksetMembers,
            editLinkedEnabled = editLinkedEnabled,
            onToggleEditLinked = onToggleEditLinked,
            onSelectObject = onSelectObject,
        )
    }
}

@Composable
private fun BuildStudioCreateTabHost(
    backend: BuildMutationBackend,
    selectedObject: SimObject?,
    rlvaAllowsRez: Boolean,
    rlvaAllowsEdit: Boolean,
    multiSelectEnabled: Boolean,
    canLink: Boolean,
    effectiveSelectedIds: List<Long>,
    rootLocalId: Long?,
    onToggleMultiSelect: (Boolean) -> Unit,
    onClearMultiSelect: () -> Unit,
    onLinkSelected: () -> Unit,
    onRequestDelete: () -> Unit,
    onOpenRezStudioPlan: () -> Unit,
    onOpenImportOxp: () -> Unit,
    gridSettings: BuildGridSettings,
    onUpdateGridSettings: ((BuildGridSettings) -> BuildGridSettings) -> Unit,
    defaultCreationPermissions: app.linkpoint.core.model.DefaultCreationPermissions,
    onUpdateDefaultCreationPermissions: ((app.linkpoint.core.model.DefaultCreationPermissions) -> app.linkpoint.core.model.DefaultCreationPermissions) -> Unit,
    foliageSelection: FoliageRezzerSelectionState,
    selectionModes: BuildStudioSelectionModes,
    onStatus: (String, Boolean) -> Unit,
) {
    LocalBuildStudioRecompositionObserver.current?.onActiveTabComposition?.invoke(BuildStudioTab.CREATE)
    BuildStudioCreateTab(
        backend = backend,
        selectedObject = selectedObject,
        rlvaAllowsRez = rlvaAllowsRez,
        rlvaAllowsEdit = rlvaAllowsEdit,
        multiSelectEnabled = multiSelectEnabled,
        canLink = canLink,
        effectiveSelectedIds = effectiveSelectedIds,
        rootLocalId = rootLocalId,
        onToggleMultiSelect = onToggleMultiSelect,
        onClearMultiSelect = onClearMultiSelect,
        onLinkSelected = onLinkSelected,
        onRequestDelete = onRequestDelete,
        onOpenRezStudioPlan = onOpenRezStudioPlan,
        onOpenImportOxp = onOpenImportOxp,
        gridSettings = gridSettings,
        onUpdateGridSettings = onUpdateGridSettings,
        defaultCreationPermissions = defaultCreationPermissions,
        onUpdateDefaultCreationPermissions = onUpdateDefaultCreationPermissions,
        foliageSelection = foliageSelection,
        selectionModes = selectionModes,
        onStatus = onStatus,
    )
}

@Composable
private fun BuildStudioObjectTabHost(
    session: ViewerSession,
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    liveSelectedObject: SimObject?,
    effectiveSelectedIds: List<Long>,
    inspectInfo: ObjectInspectInfo?,
    gridSettings: BuildGridSettings,
    posSizeDecimals: Int,
    rotDecimals: Int,
    isChildPrim: Boolean,
    isObjectLocked: Boolean,
    transformFields: BuildStudioTransformFields,
    extendedFields: BuildStudioExtendedFields,
    onSelectTab: (BuildStudioTab) -> Unit,
    onRecordEditTransition: (
        BuildEditKind,
        (BuildObjectSnapshot) -> BuildObjectSnapshot,
        (BuildObjectSnapshot) -> BuildObjectSnapshot,
    ) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    host: ViewerHost,
    rlvaAllowsEdit: Boolean,
    onBufferedMetadataDirtyChange: (Boolean) -> Unit,
) {
    LocalBuildStudioRecompositionObserver.current?.onActiveTabComposition?.invoke(BuildStudioTab.OBJECT)
    val propsMap by session.objectProperties.collectAsStateWithLifecycle()
    BuildStudioObjectTab(
        backend = backend,
        selectedObject = selectedObject,
        liveSelectedObject = liveSelectedObject,
        effectiveSelectedIds = effectiveSelectedIds,
        propsMap = propsMap,
        inspectInfo = inspectInfo,
        gridSettings = gridSettings,
        posSizeDecimals = posSizeDecimals,
        rotDecimals = rotDecimals,
        isChildPrim = isChildPrim,
        isObjectLocked = isObjectLocked,
        transformFields = transformFields,
        extendedFields = extendedFields,
        onSelectTab = onSelectTab,
        onRecordEditTransition = onRecordEditTransition,
        onStatus = onStatus,
        host = host,
        rlvaAllowsEdit = rlvaAllowsEdit,
        onBufferedMetadataDirtyChange = onBufferedMetadataDirtyChange,
    )
}

@Composable
private fun BuildStudioPermissionsTabHost(
    session: ViewerSession,
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    inspectInfo: ObjectInspectInfo?,
    isConnected: Boolean,
    onOpenGroupPicker: () -> Unit,
    onOpenDeedConfirm: () -> Unit,
    onOpenBulkContentPermissions: () -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    LocalBuildStudioRecompositionObserver.current?.onActiveTabComposition?.invoke(BuildStudioTab.PERMISSIONS)
    val groups by session.groups.collectAsStateWithLifecycle()
    val knownNames by session.knownNames.collectAsStateWithLifecycle()
    BuildStudioPermissionsTab(
        backend = backend,
        selectedObject = selectedObject,
        inspectInfo = inspectInfo,
        groups = groups,
        knownNames = knownNames,
        isConnected = isConnected,
        onOpenGroupPicker = onOpenGroupPicker,
        onOpenDeedConfirm = onOpenDeedConfirm,
        onOpenBulkContentPermissions = onOpenBulkContentPermissions,
        onStatus = onStatus,
    )
}

@Composable
private fun BuildStudioShapeTabHost(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    shapeParams: PrimParams,
    onShapeParamsChange: (PrimParams) -> Unit,
    sculptInfo: SculptInfo?,
    onSculptInfoChange: (SculptInfo?) -> Unit,
    shapeClipboard: BuildShapeClipboard?,
    onShapeClipboardChange: (BuildShapeClipboard) -> Unit,
    canModifyObject: Boolean,
    readOnlyMsg: String,
    assetDisplayNameCache: BuildStudioAssetDisplayNameCache,
    historyRevision: Int,
    onOpenAssetPicker: (Int, String, (UUID, String) -> Unit) -> Unit,
    onRecordShapeEdit: (PrimParams, SculptInfo?) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    host: ViewerHost,
) {
    LocalBuildStudioRecompositionObserver.current?.onActiveTabComposition?.invoke(BuildStudioTab.SHAPE)
    BuildStudioShapeTab(
        backend = backend,
        selectedObject = selectedObject,
        shapeParams = shapeParams,
        onShapeParamsChange = onShapeParamsChange,
        sculptInfo = sculptInfo,
        onSculptInfoChange = onSculptInfoChange,
        shapeClipboard = shapeClipboard,
        onShapeClipboardChange = onShapeClipboardChange,
        canModifyObject = canModifyObject,
        readOnlyMsg = readOnlyMsg,
        assetDisplayNames = assetDisplayNameCache.assetDisplayNames,
        historyRevision = historyRevision,
        onOpenAssetPicker = onOpenAssetPicker,
        onRecordShapeEdit = onRecordShapeEdit,
        onStatus = onStatus,
        host = host,
    )
}

@Composable
private fun BuildStudioTextureTabHost(
    session: ViewerSession,
    backend: BuildMutationBackend,
    swatchSession: BuildStudioMaterialSwatchSession,
    selectedObject: SimObject,
    effectiveSelectedIds: List<Long>,
    isTextureTabActive: Boolean,
    initialFaceIndex: Int,
    extendedFields: BuildStudioExtendedFields,
    historyRevision: Int,
    copiedFace: CopiedFaceParameters?,
    onCopiedFaceChange: (CopiedFaceParameters?) -> Unit,
    assetDisplayNameCache: BuildStudioAssetDisplayNameCache,
    canModifyObject: Boolean,
    readOnlyMsg: String,
    onOpenAssetPicker: (Int, String, (UUID, String) -> Unit) -> Unit,
    onRecordTextureEdit: (BuildTextureSnapshot, BuildTextureSnapshot) -> Unit,
    onRecordLegacyMaterialEdit: (
        BuildTextureSnapshot,
        BuildTextureSnapshot,
        BuildLegacyMaterialSnapshot,
        BuildLegacyMaterialSnapshot,
    ) -> Unit,
    onRecordPbrMaterialEdit: (
        BuildTextureSnapshot,
        BuildTextureSnapshot,
        BuildLegacyMaterialSnapshot,
        BuildLegacyMaterialSnapshot,
        BuildPbrMaterialSnapshot,
        BuildPbrMaterialSnapshot,
    ) -> Unit,
    onStartFaceDropper: (() -> Unit)?,
    onStatus: (String, Boolean) -> Unit,
    onClose: () -> Unit,
    materialEnv: BuildMaterialEnvironment,
    colorSampler: BuildStudioColorSamplerState,
) {
    LocalBuildStudioRecompositionObserver.current?.onActiveTabComposition?.invoke(BuildStudioTab.TEXTURE)
    val capabilities by session.capabilities.collectAsStateWithLifecycle()
    BuildStudioTextureTab(
        backend = backend,
        swatchSession = swatchSession,
        selectedObject = selectedObject,
        effectiveSelectedIds = effectiveSelectedIds,
        isTextureTabActive = isTextureTabActive,
        initialFaceIndex = initialFaceIndex,
        extendedFields = extendedFields,
        historyRevision = historyRevision,
        copiedFace = copiedFace,
        onCopiedFaceChange = onCopiedFaceChange,
        capabilities = capabilities,
        assetDisplayNames = assetDisplayNameCache.assetDisplayNames,
        canModifyObject = canModifyObject,
        readOnlyMsg = readOnlyMsg,
        onOpenAssetPicker = onOpenAssetPicker,
        onRecordTextureEdit = onRecordTextureEdit,
        onRecordLegacyMaterialEdit = onRecordLegacyMaterialEdit,
        onRecordPbrMaterialEdit = onRecordPbrMaterialEdit,
        onStartFaceDropper = onStartFaceDropper,
        onStatus = onStatus,
        onClose = onClose,
        materialEnv = materialEnv,
        colorSampler = colorSampler,
    )
}

@Composable
private fun BuildStudioFeaturesTabHost(
    session: ViewerSession,
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    inspectInfo: ObjectInspectInfo?,
    assetDisplayNameCache: BuildStudioAssetDisplayNameCache,
    rlvaAllowsEdit: Boolean,
    onOpenAssetPicker: (Int, String, (UUID, String) -> Unit) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    host: ViewerHost,
    onRecordFeatureEdit: (BuildFeaturesSnapshot, BuildFeaturesSnapshot) -> Unit,
    colorSampler: BuildStudioColorSamplerState,
) {
    LocalBuildStudioRecompositionObserver.current?.onActiveTabComposition?.invoke(BuildStudioTab.FEATURES)
    val capabilities by session.capabilities.collectAsStateWithLifecycle()
    BuildStudioFeaturesTab(
        backend = backend,
        selectedObject = selectedObject,
        inspectInfo = inspectInfo,
        assetDisplayNames = assetDisplayNameCache.assetDisplayNames,
        capabilities = capabilities,
        rlvaAllowsEdit = rlvaAllowsEdit,
        onOpenAssetPicker = onOpenAssetPicker,
        onStatus = onStatus,
        host = host,
        onRecordFeatureEdit = onRecordFeatureEdit,
        colorSampler = colorSampler,
    )
}

@Composable
private fun BuildStudioContentsTabHost(
    host: ViewerHost,
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    inspectInfo: ObjectInspectInfo?,
    isConnected: Boolean,
    rlvaAllowsEdit: Boolean,
    rlvaAllowsViewNote: Boolean,
    rlvaAllowsViewScript: Boolean,
    copyingContents: Boolean,
    copyWearFeedback: AsyncActionFeedback,
    onClearCopyWearError: () -> Unit,
    onCopyWearError: (String) -> Unit,
    onShowAddItemDialog: () -> Unit,
    onEditScript: (TaskInventoryItem) -> Unit,
    onViewNotecard: (TaskInventoryItem) -> Unit,
    onRequestDeleteItem: (TaskInventoryItem) -> Unit,
    onOpenBulkContentPermissions: () -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    LocalBuildStudioRecompositionObserver.current?.onActiveTabComposition?.invoke(BuildStudioTab.CONTENTS)
    val session = host.session
    val objId = selectedObject.fullId
    val taskInventories by session.taskInventories.collectAsStateWithLifecycle()
    val taskInventoryStates by session.taskInventoryStates.collectAsStateWithLifecycle()
    val scriptStatusMap by session.scriptRunningStates.collectAsStateWithLifecycle()

    val selectedTaskInventoryMissing = objId != null && taskInventories[objId] == null && taskInventoryStates[objId] == null
    LaunchedEffect(selectedObject.localId, isConnected, selectedTaskInventoryMissing) {
        if (isConnected) {
            val alreadyLoading = objId != null && taskInventoryStates[objId] is TaskInventoryLoadState.Loading
            if (selectedTaskInventoryMissing || !alreadyLoading) {
                val _ = runConnectedSessionAction(session) {
                    session.requestTaskInventory(selectedObject.localId)
                }
            }
        }
    }

    BuildStudioContentsTab(
        backend = backend,
        selectedObject = selectedObject,
        inspectInfo = inspectInfo,
        items = objId?.let { taskInventories[it] },
        loadState = objId?.let { taskInventoryStates[it] },
        scriptStatusMap = scriptStatusMap,
        host = host,
        rlvaAllowsEdit = rlvaAllowsEdit,
        rlvaAllowsViewNote = rlvaAllowsViewNote,
        rlvaAllowsViewScript = rlvaAllowsViewScript,
        copyingContents = copyingContents,
        copyWearFeedback = copyWearFeedback,
        onClearCopyWearError = onClearCopyWearError,
        onCopyWearError = onCopyWearError,
        onShowAddItemDialog = onShowAddItemDialog,
        onEditScript = onEditScript,
        onViewNotecard = onViewNotecard,
        onRequestDeleteItem = onRequestDeleteItem,
        onOpenBulkContentPermissions = onOpenBulkContentPermissions,
        onStatus = onStatus,
    )
}

@Composable
private fun BuildStudioAlignTabHost(
    session: ViewerSession,
    effectiveSelectedIds: List<Long>,
    rootLocalId: Long?,
    isConnected: Boolean,
    onExecuteAlign: (AlignMode, AlignAxis, AlignEdge, Boolean) -> Unit,
) {
    LocalBuildStudioRecompositionObserver.current?.onActiveTabComposition?.invoke(BuildStudioTab.ALIGN)
    val initialPromotedRoots = remember(session, effectiveSelectedIds) {
        PrimAlignSolver.promoteLinksetRoots(session.scene, effectiveSelectedIds)
    }
    val promotedAlignRootsFlow = remember(session, effectiveSelectedIds) {
        session.scene.structuralRevision
            .map { effectiveSelectedIds to PrimAlignSolver.promoteLinksetRoots(session.scene, effectiveSelectedIds) }
            .distinctUntilChanged()
    }
    val collectedPromotedRoots = promotedAlignRootsFlow
        .collectAsStateWithLifecycle(initialValue = effectiveSelectedIds to initialPromotedRoots)
        .value
    val promotedAlignRoots = if (collectedPromotedRoots.first == effectiveSelectedIds) {
        collectedPromotedRoots.second
    } else {
        initialPromotedRoots
    }
    val alignAnchorRootId = resolveAlignAnchorRootId(promotedAlignRoots, rootLocalId)
    BuildStudioAlignTab(
        promotedRoots = promotedAlignRoots,
        anchorRootId = alignAnchorRootId,
        isConnected = isConnected,
        onExecuteAlign = onExecuteAlign,
    )
}

@Composable
private fun BuildStudioGroupDeedDialogsHost(
    session: ViewerSession,
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    inspectInfo: ObjectInspectInfo?,
    showGroupPickerState: MutableState<Boolean>,
    showDeedConfirmState: MutableState<Boolean>,
    onStatus: (String, Boolean) -> Unit,
) {
    val groups by session.groups.collectAsStateWithLifecycle()
    val knownNames by session.knownNames.collectAsStateWithLifecycle()
    BuildStudioGroupDeedDialogs(
        backend = backend,
        selectedObject = selectedObject,
        inspectInfo = inspectInfo,
        groups = groups,
        knownNames = knownNames,
        showGroupPickerState = showGroupPickerState,
        showDeedConfirmState = showDeedConfirmState,
        onStatus = onStatus,
    )
}

@Composable
private fun BuildStudioAddItemDialogHost(
    host: ViewerHost,
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    inspectInfo: ObjectInspectInfo?,
    canMutateContents: Boolean,
    canModifyObject: Boolean,
    readOnlyObjectMsg: String,
    onDismiss: () -> Unit,
    onRequestNoCopyMove: (InventoryItem) -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val inventoryState by host.session.inventory.collectAsStateWithLifecycle()
    val crawlProgress by host.session.inventoryCrawlProgress.collectAsStateWithLifecycle()
    BuildStudioAddItemDialog(
        host = host,
        backend = backend,
        selectedObject = selectedObject,
        inspectInfo = inspectInfo,
        inventoryState = inventoryState,
        isCrawling = crawlProgress.isCrawling,
        canMutateContents = canMutateContents,
        canModifyObject = canModifyObject,
        readOnlyObjectMsg = readOnlyObjectMsg,
        onDismiss = onDismiss,
        onRequestNoCopyMove = onRequestNoCopyMove,
        onStatus = onStatus,
    )
}

@Composable
private fun BuildStudioScopedBulkContentPermissionsHost(
    session: ViewerSession,
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    liveSelectedObject: SimObject?,
    inspectInfo: ObjectInspectInfo?,
    canMutate: Boolean,
    readOnlyMessage: String,
    onDismiss: () -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val propsMap by session.objectProperties.collectAsStateWithLifecycle()
    val linksetMembers = rememberScopedLinksetMembers(session, liveSelectedObject ?: selectedObject)
    BuildStudioBulkContentPermissionsHost(
        backend = backend,
        selectedObject = selectedObject,
        linksetMembers = linksetMembers,
        inspectInfo = inspectInfo,
        propsMap = propsMap,
        canMutate = canMutate,
        readOnlyMessage = readOnlyMessage,
        onDismiss = onDismiss,
        onStatus = onStatus,
    )
}

internal val BuildStudioPasteIcon
    get() = Icons.Filled.ContentPaste
