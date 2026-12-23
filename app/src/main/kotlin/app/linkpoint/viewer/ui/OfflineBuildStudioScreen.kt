package app.linkpoint.viewer.ui

import android.content.Context
import android.content.res.Resources
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.LocalTextureStore
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.scene.BuildCoordinateFrame
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LocalScenePrimMapper
import app.linkpoint.core.scene.ParcelBudgetPreset
import app.linkpoint.core.scene.PrimToColladaExporter
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TransformAxis
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.toLocalScenePrim
import app.linkpoint.core.scene.toSimObject
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.viewer.LocalGridRuntime
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.OfflineBuildStudioController
import app.linkpoint.viewer.OfflineBuildStudioPersistenceState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ViewerHostLocalTextureController
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.AdaptiveCoordinateInputGroup
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedUndoRedoHeaderActions
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.world.ArSpatialInspectorSubject
import app.linkpoint.viewer.world.ArSpatialSubjectAdapter
import app.linkpoint.viewer.world.BuildStudioCameraState
import app.linkpoint.viewer.world.BuildStudioPreFlightDecision
import app.linkpoint.viewer.world.BuildStudioViewportRenderer
import app.linkpoint.viewer.world.DressingRoomLightingPreset
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.OfflineBuildStudioSession
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.RenderMemoryTrimmable
import app.linkpoint.viewer.world.shared.GizmoCoordFrame
import app.linkpoint.viewer.world.shared.GizmoMode
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import app.linkpoint.viewer.world.shared.ViewportGizmoKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID

private data class OfflineAssetPickerRequest(
    val assetType: Int,
    val title: String,
    val onPicked: (UUID, String) -> Unit,
)

internal data class OfflineBuildUndoRedoUiState(
    val canUndo: Boolean,
    val canRedo: Boolean,
    val undoContentDesc: String,
    val redoContentDesc: String,
)

internal fun resolveOfflineBuildUndoRedoUiState(
    resources: Resources,
    nextUndoEntry: OfflineSceneHistoryEntry?,
    nextRedoEntry: OfflineSceneHistoryEntry?,
): OfflineBuildUndoRedoUiState {
    val undoContentDesc = if (nextUndoEntry != null) {
        resources.getString(
            R.string.world_build_undo_kind_cd,
            resources.getString(nextUndoEntry.kind.labelRes),
        )
    } else {
        resources.getString(R.string.shell_undo_action)
    }
    val redoContentDesc = if (nextRedoEntry != null) {
        resources.getString(
            R.string.world_build_redo_kind_cd,
            resources.getString(nextRedoEntry.kind.labelRes),
        )
    } else {
        resources.getString(R.string.shell_redo_action)
    }
    return OfflineBuildUndoRedoUiState(
        canUndo = nextUndoEntry != null,
        canRedo = nextRedoEntry != null,
        undoContentDesc = undoContentDesc,
        redoContentDesc = redoContentDesc,
    )
}

private fun formatOfflineHistoryStatus(
    resources: Resources,
    entry: OfflineSceneHistoryEntry,
    isRedo: Boolean,
): String {
    val kindLabel = resources.getString(entry.kind.labelRes)
    val count = entry.affectedPrimCount
    val pluralRes = if (isRedo) {
        R.plurals.offline_build_history_redo_applied
    } else {
        R.plurals.offline_build_history_undo_applied
    }
    return resources.getQuantityString(pluralRes, count, kindLabel, count)
}

internal fun formatOfflineColladaExportSuccess(
    resources: Resources,
    format: OfflineColladaExportFormat,
    summary: OfflineColladaExportSummary,
): String {
    val baseMessage = when (format) {
        OfflineColladaExportFormat.SINGLE_DAE -> resources.getQuantityString(
            R.plurals.offline_build_collada_exported_dae,
            summary.primCount,
            summary.primCount,
            summary.triangleCount,
        )

        OfflineColladaExportFormat.LOD_ZIP_PACKAGE -> resources.getQuantityString(
            R.plurals.offline_build_collada_exported_lod_zip,
            summary.primCount,
            summary.primCount,
            summary.fileCount,
        )
    }
    if (summary.warnings.isEmpty()) return baseMessage
    val warningSuffix = resources.getQuantityString(
        R.plurals.offline_build_collada_warnings_suffix,
        summary.warnings.size,
        summary.warnings.size,
    )
    return baseMessage + warningSuffix
}

internal fun formatOfflineColladaExportError(
    resources: Resources,
    error: Throwable,
): String = when (error) {
    is PrimToColladaExporter.FaceLimitExceededException -> resources.getString(
        R.string.offline_build_collada_face_limit_error,
        error.primName,
        error.faceCount,
        error.maxFaces,
    )

    else -> resources.getString(
        R.string.offline_build_collada_export_failed,
        error.message?.takeIf { it.isNotBlank() }
            ?: resources.getString(R.string.shell_dest_unknown_error),
    )
}

/**
 * Standalone offline Build Studio workspace backed by a local in-memory [OfflineBuildStudioState].
 *
 * Hosts decoupled grid controls ([BuildStudioGridFrameBar], [BuildStudioGridOptionsDialog],
 * [BuildStudioSizeStretchToggles]), pure-Kotlin legacy texture editing ([BuildStudioTextureLogic]),
 * multi-prim alignment ([BuildStudioAlignTab]), unified local undo/redo ([OfflineSceneHistory]),
 * and a minimal prim inspector without accessing any live network session.
 */
@Composable
internal fun OfflineBuildStudioScreen(
    modifier: Modifier = Modifier,
    controller: OfflineBuildStudioController? = null,
    state: OfflineBuildStudioState = controller?.state ?: remember { OfflineBuildStudioState() },
    textureStore: LocalTextureStore? = null,
    host: ViewerHost? = null,
    gridKey: String = GridCacheKey.DEFAULT,
    preFlightEvaluator: ((Context, RenderEngineBackend, FilamentGraphicsApi) -> BuildStudioPreFlightDecision)? = null,
    rendererFactory: ((Context, BuildStudioPreFlightDecision) -> BuildStudioViewportRenderer)? = null,
    localAssetStore: StudioLocalAssetStore? = null,
    offlineBaseMaterialLookup: (suspend (UUID) -> GltfMaterial?)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val uiDensity = LocalDensity.current.density
    val ctx = LocalContext.current
    val resources = ctx.resources
    val hostSnack = LocalSnackbarHostState.current
    val fallbackSnack = remember { SnackbarHostState() }
    val snack = hostSnack ?: fallbackSnack
    val scope = rememberCoroutineScope()
    val tierDefaults = remember(ctx) { LocalGridRuntime.resolveDeviceTierDefaults(ctx) }
    val persistenceState by if (controller != null) {
        controller.persistenceState.collectAsStateWithLifecycle()
    } else {
        remember { mutableStateOf(OfflineBuildStudioPersistenceState(isInitialized = true)) }
    }

    LaunchedEffect(controller) {
        controller?.ensureLoaded()
    }
    DisposableEffect(controller) {
        onDispose {
            controller?.flushPendingAutosave()
        }
    }

    val fallbackDeviceTierFlow = remember { MutableStateFlow(DeviceTier.STANDARD) }
    val fallbackBackendFlow = remember { MutableStateFlow(RenderEngineBackend.FILAMENT) }
    val fallbackApiFlow = remember { MutableStateFlow(FilamentGraphicsApi.AUTO) }
    val deviceTier by (host?.deviceTierState ?: fallbackDeviceTierFlow).collectAsStateWithLifecycle()
    val requestedBackend by (host?.renderEngineBackend ?: fallbackBackendFlow).collectAsStateWithLifecycle()
    val filamentApiPreference by (host?.filamentGraphicsApi ?: fallbackApiFlow).collectAsStateWithLifecycle()
    val fallbackMemoryBudget = remember {
        MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * 1024L * 1024L,
            totalDeviceRamBytes = 6L * 1024L * 1024L * 1024L,
            isLowRamDevice = false,
            deviceTier = DeviceTier.STANDARD,
        )
    }
    val memoryBudgetProfile = host?.memoryBudgetProfile ?: fallbackMemoryBudget
    val effectiveLocalAssetStore: StudioLocalAssetStore = localAssetStore
        ?: (textureStore as? StudioLocalAssetStore)
        ?: host?.studioLocalAssetStore
        ?: remember(ctx, deviceTier, memoryBudgetProfile) {
            ViewerHostLocalTextureController.createStudioLocalAssetStore(
                filesDir = ctx.filesDir,
                deviceTier = deviceTier,
                localTextureCacheBytes = memoryBudgetProfile.localTextureCacheBytes,
            )
        }
    val effectiveTextureStore: LocalTextureStore = textureStore ?: effectiveLocalAssetStore
    LaunchedEffect(effectiveLocalAssetStore) {
        effectiveLocalAssetStore.ensureLoadedAsync()
    }
    val localTextureEntries by effectiveLocalAssetStore.activeEntries.collectAsStateWithLifecycle()
    val assetDisplayNames: Map<UUID, String> = remember(localTextureEntries) {
        localTextureEntries.associate { it.id to it.displayName }
    }
    val resolvedOfflineBaseMaterialLookup: (suspend (UUID) -> GltfMaterial?)? =
        offlineBaseMaterialLookup ?: remember(host, gridKey) {
            val cache = host?.caches ?: return@remember null
            val effectiveGrid = GridCacheKey.sanitize(gridKey)
            val lookup: suspend (UUID) -> GltfMaterial? = { matId: UUID ->
                val bytes = cache.readCachedBytesForGrid(effectiveGrid, CacheBucket.GLTF_ASSETS, "mat_$matId")
                bytes?.let { runCatching { GltfMaterial.parseAsset(it) }.getOrNull() }
            }
            lookup
        }
    var activeAssetPicker by remember { mutableStateOf<OfflineAssetPickerRequest?>(null) }
    val openOfflineAssetPicker: (Int, String, (UUID, String) -> Unit) -> Unit = { assetType, title, onPicked ->
        activeAssetPicker = OfflineAssetPickerRequest(
            assetType = assetType,
            title = title,
            onPicked = onPicked,
        )
    }
    val registerAsActiveEngine: ((RenderMemoryTrimmable) -> Unit)? = remember(host) {
        host?.let { h -> { engine -> h.registerActiveRenderEngine(engine) } }
    }
    val unregisterAsActiveEngine: ((RenderMemoryTrimmable) -> Unit)? = remember(host) {
        host?.let { h -> { engine -> h.unregisterActiveRenderEngine(engine) } }
    }

    val studioSession = remember(state) {
        OfflineBuildStudioSession(scene = state.scene)
    }

    val backend = remember(state) { OfflineSceneBuildBackend(state) }
    var activeTab by rememberSaveable { mutableStateOf(BuildStudioTab.OBJECT) }
    var createPreset by rememberSaveable { mutableStateOf(OfflinePrimShapePreset.BOX) }
    var showGridOptionsDialog by rememberSaveable { mutableStateOf(false) }
    var showWeightBreakdown by rememberSaveable { mutableStateOf(false) }
    var showBudgetControls by rememberSaveable { mutableStateOf(false) }
    var customBudgetInput by rememberSaveable { mutableStateOf("") }
    var showColladaExportDialog by rememberSaveable { mutableStateOf(false) }
    var arInspectorSubject by remember { mutableStateOf<ArSpatialInspectorSubject?>(null) }
    var isExportingCollada by remember { mutableStateOf(false) }
    var stagedExportPath by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingExportFormat by rememberSaveable { mutableStateOf(OfflineColladaExportFormat.SINGLE_DAE) }
    var stagedExportPrimCount by rememberSaveable { mutableStateOf(0) }
    var stagedExportGeometryCount by rememberSaveable { mutableStateOf(0) }
    var stagedExportTriangleCount by rememberSaveable { mutableStateOf(0) }
    var stagedExportFileCount by rememberSaveable { mutableStateOf(0) }
    var stagedExportWarningCount by rememberSaveable { mutableStateOf(0) }
    var statusBanner by remember { mutableStateOf<BuildStudioStatus?>(null) }
    var pfsWorking by remember { mutableStateOf(false) }

    val openPfsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        pfsWorking = true
        statusBanner = null
        val _ = scope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val fileName = resolveDocumentDisplayName(ctx, uri)
                    val imported = ctx.contentResolver.openInputStream(uri)?.use { input ->
                        if (controller != null) {
                            controller.importPfs(input)
                        } else {
                            val parsed = PrimforgeProjectCodec.read(
                                input = input,
                                limits = tierDefaults.pfsReadLimits,
                            )
                            val restored = parsed.project.prims.map { it.toSimObject() }
                            withContext(Dispatchers.Main.immediate) {
                                state.replaceSceneObjects(restored, clearHistory = true, notifyMutation = false)
                            }
                            parsed
                        }
                    } ?: error(ctx.getString(R.string.shell_dest_oar_import_open_failed))
                    Result.success(fileName to imported)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
            pfsWorking = false
            result.fold(
                onSuccess = { (fileName, imported) ->
                    val label = fileName ?: imported.project.manifest.projectName
                    statusBanner = BuildStudioStatus(
                        message = ctx.getString(
                            R.string.shell_dest_pfs_opened,
                            label,
                            imported.project.prims.size,
                            imported.project.assets.size,
                        ),
                        isError = false,
                    )
                },
                onFailure = { err ->
                    statusBanner = BuildStudioStatus(
                        message = ctx.getString(
                            R.string.shell_dest_pfs_failed,
                            err.message?.takeIf { it.isNotBlank() } ?: ctx.getString(R.string.shell_dest_unknown_error),
                        ),
                        isError = true,
                    )
                },
            )
        }
    }

    val savePfsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        pfsWorking = true
        statusBanner = null
        val _ = scope.launch {
            val result = withContext(Dispatchers.IO) {
                SafDocumentWriter.writeStream(
                    context = ctx,
                    uri = uri,
                    openErrorMessage = ctx.getString(R.string.shell_dest_oar_open_failed),
                ) { output ->
                    if (controller != null) {
                        controller.exportPfs(output)
                    } else {
                        val prims = state.scene.snapshot()
                            .sortedBy { it.localId }
                            .map { it.toLocalScenePrim() }
                        val assets = LocalScenePrimMapper.collectReferencedLocalTextureAssets(
                            prims,
                            effectiveTextureStore,
                        )
                        PrimforgeProjectCodec.write(
                            project = PrimforgeProject(
                                manifest = PfsManifest(projectName = OfflineBuildStudioController.DEFAULT_PROJECT_NAME),
                                regionName = OfflineBuildStudioController.DEFAULT_PROJECT_NAME,
                                prims = prims,
                                assets = assets,
                            ),
                            output = output,
                        )
                    }
                }
            }
            pfsWorking = false
            result.fold(
                onSuccess = { exported ->
                    statusBanner = BuildStudioStatus(
                        message = ctx.getString(
                            R.string.shell_dest_pfs_saved,
                            exported.primCount,
                            AssetCacheManager.formatBytes(exported.bytesWritten),
                        ),
                        isError = false,
                    )
                },
                onFailure = { err ->
                    statusBanner = BuildStudioStatus(
                        message = ctx.getString(
                            R.string.shell_dest_pfs_failed,
                            err.message?.takeIf { it.isNotBlank() } ?: ctx.getString(R.string.shell_dest_unknown_error),
                        ),
                        isError = true,
                    )
                },
            )
        }
    }

    var gizmoMode by rememberSaveable { mutableStateOf(GizmoMode.TRANSLATE) }
    var lightingPreset by rememberSaveable { mutableStateOf(DressingRoomLightingPreset.SOFT_STUDIO) }
    var force2DFallback by rememberSaveable { mutableStateOf(false) }
    var cameraState by remember(state) {
        val (initialCenter, initialRadius) = state.computeFocusTargetAndRadius(useSelectionOnly = true)
        mutableStateOf(
            BuildStudioCameraState.reset().focusOn(initialCenter, initialRadius),
        )
    }
    val setStatus: (String, Boolean) -> Unit = { msg, isError ->
        statusBanner = BuildStudioStatus(message = msg, isError = isError)
    }

    val prims = state.primsSnapshot()
    val advisoryEstimate = state.advisoryLandImpactEstimate()
    val budgetEvaluation = state.parcelBudgetEvaluation()
    val selectedPrim = state.primarySelectedPrim()
    val promotedRoots = state.promotedSelectedRoots()
    val anchorRootId = resolveAlignAnchorRootId(promotedRoots, state.primarySelectedId)
    val undoRedoUi = resolveOfflineBuildUndoRedoUiState(
        resources = resources,
        nextUndoEntry = state.nextUndoEntry,
        nextRedoEntry = state.nextRedoEntry,
    )

    val gizmoConfig = remember(
        state.selectedLocalIds,
        state.gridSettings,
        gizmoMode,
        uiDensity,
    ) {
        ViewportGizmoConfig(
            kind = ViewportGizmoKind.BUILD_STUDIO,
            mode = gizmoMode,
            coordFrame = if (state.gridSettings.frame == BuildCoordinateFrame.LOCAL) {
                GizmoCoordFrame.LOCAL
            } else {
                GizmoCoordFrame.WORLD
            },
            snapEnabled = state.gridSettings.snapEnabled,
            gridSnapMeters = state.gridSettings.effectiveLinearStepMeters,
            angleSnapDegrees = state.gridSettings.rotationStepDegrees,
            scaleSnapMeters = state.gridSettings.effectiveLinearStepMeters,
            selectedLocalIds = state.selectedLocalIds,
            density = uiDensity,
        )
    }

    val gizmoCallbacks = remember(state) {
        ViewportGizmoCallbacks(
            onBuildTransformApply = { updates, isFinal, beforePositions ->
                state.applyGizmoTransformUpdates(
                    updates = updates,
                    isFinal = isFinal,
                    beforePositions = beforePositions,
                )
            },
        )
    }

    fun clearStagedExport(deleteFile: Boolean) {
        val pathToDelete = stagedExportPath
        stagedExportPath = null
        stagedExportPrimCount = 0
        stagedExportGeometryCount = 0
        stagedExportTriangleCount = 0
        stagedExportFileCount = 0
        stagedExportWarningCount = 0
        if (deleteFile && !pathToDelete.isNullOrBlank()) {
            val _ = scope.launch(Dispatchers.IO) {
                val _ = File(pathToDelete).delete()
            }
        }
    }

    fun launchColladaWrite(uri: Uri) {
        val path = stagedExportPath
        val format = pendingExportFormat
        val summary = OfflineColladaExportSummary(
            primCount = stagedExportPrimCount,
            geometryCount = stagedExportGeometryCount,
            triangleCount = stagedExportTriangleCount,
            fileCount = stagedExportFileCount,
            warnings = List(stagedExportWarningCount) { "" },
        )
        clearStagedExport(deleteFile = false)
        isExportingCollada = true
        statusBanner = null
        val _ = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val stagedFile = path?.takeIf { it.isNotBlank() }?.let(::File)
                    if (stagedFile == null || !stagedFile.isFile || !stagedFile.canRead()) {
                        try {
                            val _ = DocumentsContract.deleteDocument(ctx.contentResolver, uri)
                        } catch (_: Exception) {
                            // Best-effort cleanup of empty SAF document when staged cache file is gone.
                        }
                        Result.failure(
                            FileNotFoundException(
                                ctx.getString(R.string.shell_saf_open_destination_failed),
                            ),
                        )
                    } else {
                        try {
                            SafDocumentWriter.writeStream(
                                context = ctx,
                                uri = uri,
                                openErrorMessage = ctx.getString(R.string.shell_saf_open_destination_failed),
                            ) { output ->
                                stagedFile.inputStream().use { input ->
                                    val _ = input.copyTo(output)
                                }
                                summary
                            }
                        } finally {
                            val _ = stagedFile.delete()
                        }
                    }
                }
                statusBanner = result.fold(
                    onSuccess = { completedSummary ->
                        BuildStudioStatus(
                            message = formatOfflineColladaExportSuccess(resources, format, completedSummary),
                            isError = false,
                        )
                    },
                    onFailure = { err ->
                        BuildStudioStatus(
                            message = formatOfflineColladaExportError(resources, err),
                            isError = true,
                        )
                    },
                )
            } finally {
                isExportingCollada = false
            }
        }
    }

    val exportDaeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(OfflineColladaExportHelper.MIME_TYPE_DAE),
    ) { uri ->
        if (uri != null) {
            launchColladaWrite(uri)
        } else {
            clearStagedExport(deleteFile = true)
        }
    }

    val exportLodZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(OfflineColladaExportHelper.MIME_TYPE_ZIP),
    ) { uri ->
        if (uri != null) {
            launchColladaWrite(uri)
        } else {
            clearStagedExport(deleteFile = true)
        }
    }

    if (showGridOptionsDialog) {
        BuildStudioGridOptionsDialog(
            settings = state.gridSettings,
            onDismiss = { showGridOptionsDialog = false },
            onSave = { updated ->
                state.updateGridSettings(updated)
                showGridOptionsDialog = false
            },
        )
    }

    if (showColladaExportDialog) {
        OfflineColladaExportDialog(
            allPrims = prims,
            selectedLocalIds = state.selectedLocalIds,
            isExporting = isExportingCollada,
            onDismiss = { showColladaExportDialog = false },
            onConfirmExport = { targetPrims, format, policy ->
                showColladaExportDialog = false
                clearStagedExport(deleteFile = true)
                isExportingCollada = true
                statusBanner = null
                val _ = scope.launch {
                    val stagedResult = try {
                        val staged = withContext(Dispatchers.IO) {
                            OfflineColladaExportHelper.stageExportToCacheFile(
                                prims = targetPrims,
                                format = format,
                                cacheDir = ctx.cacheDir,
                                faceLimitPolicy = policy,
                            )
                        }
                        Result.success(staged)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        Result.failure(t)
                    } finally {
                        isExportingCollada = false
                    }
                    stagedResult.fold(
                        onSuccess = { staged ->
                            stagedExportPath = staged.file.absolutePath
                            pendingExportFormat = format
                            stagedExportPrimCount = staged.summary.primCount
                            stagedExportGeometryCount = staged.summary.geometryCount
                            stagedExportTriangleCount = staged.summary.triangleCount
                            stagedExportFileCount = staged.summary.fileCount
                            stagedExportWarningCount = staged.summary.warnings.size
                            val filename = OfflineColladaExportHelper.suggestedFilename(format)
                            val launcher = when (format) {
                                OfflineColladaExportFormat.SINGLE_DAE -> exportDaeLauncher
                                OfflineColladaExportFormat.LOD_ZIP_PACKAGE -> exportLodZipLauncher
                            }
                            val _ = launcher.safeLaunch(filename) {
                                clearStagedExport(deleteFile = true)
                                statusBanner = BuildStudioStatus(
                                    message = ctx.getString(R.string.picker_file_unavailable),
                                    isError = true,
                                )
                            }
                        },
                        onFailure = { err ->
                            statusBanner = BuildStudioStatus(
                                message = formatOfflineColladaExportError(resources, err),
                                isError = true,
                            )
                        },
                    )
                }
            },
        )
    }

    arInspectorSubject?.let { subject ->
        ArSpatialInspectorSheet(
            subject = subject,
            onDismiss = { arInspectorSubject = null },
            deviceTier = deviceTier,
            memoryBudgetProfile = memoryBudgetProfile,
            assetCacheManager = host?.caches,
            gridKey = gridKey,
            filamentApiPreference = filamentApiPreference,
            trimEventFlow = host?.buildStudioTrimEvent,
            registerAsActiveEngine = registerAsActiveEngine,
            unregisterAsActiveEngine = unregisterAsActiveEngine,
        )
    }

    val viewportContentDescription = stringResource(R.string.offline_build_studio_viewport_cd)
    val inspectorScrollState = rememberScrollState()

    val viewportPane: @Composable (Modifier, Boolean) -> Unit = { paneModifier, fillViewportHeight ->
        Column(
            modifier = paneModifier,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val viewportModifier = if (fillViewportHeight) {
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
            } else {
                Modifier
                    .fillMaxWidth()
                    .height(if (force2DFallback) 96.dp else 188.dp)
            }
            OfflineBuildStudioViewport(
                session = studioSession,
                deviceTier = deviceTier,
                memoryBudgetProfile = memoryBudgetProfile,
                cameraState = cameraState,
                onCameraChange = { cameraState = it },
                gizmoConfig = gizmoConfig,
                gizmoCallbacks = gizmoCallbacks,
                onGizmoModeChange = { gizmoMode = it },
                onGizmoCoordFrameToggle = {
                    val nextFrame = if (state.gridSettings.frame == BuildCoordinateFrame.LOCAL) {
                        BuildCoordinateFrame.WORLD
                    } else {
                        BuildCoordinateFrame.LOCAL
                    }
                    state.selectCoordinateFrame(nextFrame)
                },
                onGizmoSnapToggle = { state.toggleSnap(!state.gridSettings.snapEnabled) },
                onPickHit = { hit ->
                    if (hit == null) {
                        state.clearSelection()
                    } else {
                        state.selectPrim(hit.obj.localId)
                    }
                },
                viewportContentDescription = viewportContentDescription,
                modifier = viewportModifier.clip(look.cardShape),
                assetCacheManager = host?.caches,
                localAssetStore = effectiveLocalAssetStore,
                gridKey = gridKey,
                lightingPreset = lightingPreset,
                sceneGeometryVersion = state.sceneGeometryVersion,
                sceneTransformVersion = state.sceneTransformVersion,
                paused = arInspectorSubject != null,
                forceFallback = force2DFallback,
                requestedBackend = requestedBackend,
                filamentApiPreference = filamentApiPreference,
                trimEventFlow = host?.buildStudioTrimEvent,
                registerAsActiveEngine = registerAsActiveEngine,
                unregisterAsActiveEngine = unregisterAsActiveEngine,
                preFlightEvaluator = preFlightEvaluator,
                rendererFactory = rendererFactory,
                fallbackContent = {
                    OfflineBuildViewportFallbackCard(
                        primCount = prims.size,
                        selectedCount = state.selectedLocalIds.size,
                    )
                },
            )

            OfflineBuildViewportControlBar(
                hasSelection = state.selectedLocalIds.isNotEmpty(),
                canInspectInAr = prims.isNotEmpty(),
                lightingPreset = lightingPreset,
                is2DMode = force2DFallback,
                onResetCamera = {
                    val (targetCenter, targetRadius) = state.computeFocusTargetAndRadius(useSelectionOnly = false)
                    cameraState = BuildStudioCameraState.reset().focusOn(targetCenter, targetRadius)
                },
                onFocusSelection = {
                    val (focusCenter, focusRadius) = state.computeFocusTargetAndRadius(useSelectionOnly = true)
                    cameraState = cameraState.focusOn(focusCenter, focusRadius)
                },
                onSelectLightingPreset = { lightingPreset = it },
                onToggle2DMode = { force2DFallback = !force2DFallback },
                onInspectInAr = {
                    val fallbackTitle = ctx.getString(R.string.offline_build_studio_title)
                    arInspectorSubject = ArSpatialSubjectAdapter.fromOfflineBuild(
                        scene = state.scene,
                        advisoryLandImpact = advisoryEstimate.landImpact,
                        title = fallbackTitle,
                    )
                },
            )
        }
    }

    val inspectorPane: @Composable (Modifier) -> Unit = { paneModifier ->
        Column(
            modifier = paneModifier
                .verticalScroll(inspectorScrollState)
                .testTag("offline_build_inspector_pane"),
            verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
        ) {
            // Header card with summary and unified scene Undo/Redo actions
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.World.BuildTools,
                                contentDescription = null,
                                tint = cs.primary,
                                modifier = Modifier.size(20.dp),
                            )
                            Column {
                                Text(
                                    text = stringResource(R.string.offline_build_studio_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = stringResource(R.string.offline_build_studio_subtitle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        ThemedUndoRedoHeaderActions(
                            canUndo = undoRedoUi.canUndo,
                            canRedo = undoRedoUi.canRedo,
                            onUndo = {
                                snack.currentSnackbarData?.dismiss()
                                val entry = state.undo()
                                if (entry != null) {
                                    statusBanner = BuildStudioStatus(
                                        message = formatOfflineHistoryStatus(resources, entry, isRedo = false),
                                        isError = false,
                                    )
                                }
                            },
                            onRedo = {
                                snack.currentSnackbarData?.dismiss()
                                val entry = state.redo()
                                if (entry != null) {
                                    statusBanner = BuildStudioStatus(
                                        message = formatOfflineHistoryStatus(resources, entry, isRedo = true),
                                        isError = false,
                                    )
                                }
                            },
                            undoTestTag = "offline_build_undo_button",
                            redoTestTag = "offline_build_redo_button",
                            undoContentDescription = undoRedoUi.undoContentDesc,
                            redoContentDescription = undoRedoUi.redoContentDesc,
                        )
                    }

                    Text(
                        text = pluralStringResource(
                            R.plurals.offline_build_studio_prim_count,
                            prims.size,
                            prims.size,
                            state.selectedLocalIds.size,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.primary,
                        modifier = Modifier.testTag("offline_build_prim_count"),
                    )

                    // Advisory Land Impact readout and budget/breakdown toggles
                    val advisorySummaryText = if (budgetEvaluation != null) {
                        stringResource(
                            R.string.offline_build_advisory_li_summary_with_budget,
                            advisoryEstimate.landImpact,
                            budgetEvaluation.targetBudget,
                        )
                    } else {
                        stringResource(
                            R.string.offline_build_advisory_li_summary,
                            advisoryEstimate.landImpact,
                        )
                    }
                    Text(
                        text = advisorySummaryText,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = if (budgetEvaluation?.isOverBudget == true) cs.error else cs.onSurface,
                        modifier = Modifier.testTag("offline_build_advisory_li_summary"),
                    )

                    if (budgetEvaluation != null && !budgetEvaluation.isOverBudget) {
                        Text(
                            text = stringResource(
                                R.string.offline_build_budget_remaining,
                                budgetEvaluation.remainingBudget,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.testTag("offline_build_budget_remaining"),
                        )
                    }

                    ThemedFlowActionRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalSpacing = 6.dp,
                    ) {
                        ThemedChip(
                            selected = showWeightBreakdown,
                            onClick = { showWeightBreakdown = !showWeightBreakdown },
                            label = {
                                Text(
                                    stringResource(
                                        if (showWeightBreakdown) {
                                            R.string.offline_build_li_breakdown_hide
                                        } else {
                                            R.string.offline_build_li_breakdown_show
                                        },
                                    ),
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_build_li_breakdown_toggle"),
                        )
                        ThemedChip(
                            selected = showBudgetControls || state.targetParcelBudget != null,
                            onClick = {
                                showBudgetControls = !showBudgetControls
                                if (showBudgetControls) {
                                    customBudgetInput = state.targetParcelBudget?.toString().orEmpty()
                                }
                            },
                            label = {
                                Text(
                                    if (state.targetParcelBudget != null) {
                                        stringResource(
                                            R.string.offline_build_budget_button_active,
                                            state.targetParcelBudget!!,
                                        )
                                    } else {
                                        stringResource(R.string.offline_build_budget_button)
                                    },
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_build_budget_toggle"),
                        )
                    }

                    if (budgetEvaluation?.isOverBudget == true) {
                        ThemedInlineStatusBanner(
                            message = stringResource(
                                R.string.offline_build_budget_over_warning,
                                budgetEvaluation.estimatedLandImpact,
                                budgetEvaluation.targetBudget,
                                budgetEvaluation.overBudgetBy,
                            ),
                            tone = StatusBadgeTone.WARNING,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("offline_build_budget_warning"),
                        )
                    }

                    if (showWeightBreakdown) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("offline_build_li_breakdown"),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            ThemedFlowActionRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalSpacing = 12.dp,
                            ) {
                                Text(
                                    text = stringResource(
                                        R.string.offline_build_li_download,
                                        LocaleFormatters.formatDecimal(advisoryEstimate.downloadWeight, decimals = 1),
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurface,
                                    modifier = Modifier.testTag("offline_build_li_download"),
                                )
                                Text(
                                    text = stringResource(
                                        R.string.offline_build_li_physics,
                                        LocaleFormatters.formatDecimal(advisoryEstimate.physicsWeight, decimals = 1),
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurface,
                                    modifier = Modifier.testTag("offline_build_li_physics"),
                                )
                                Text(
                                    text = stringResource(
                                        R.string.offline_build_li_server,
                                        LocaleFormatters.formatDecimal(advisoryEstimate.serverWeight, decimals = 1),
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurface,
                                    modifier = Modifier.testTag("offline_build_li_server"),
                                )
                            }
                            Text(
                                text = stringResource(R.string.offline_build_advisory_li_note),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.testTag("offline_build_advisory_li_note"),
                            )
                        }
                    }

                    if (showBudgetControls) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("offline_build_budget_controls"),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.offline_build_budget_title),
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.onSurfaceVariant,
                            )
                            ThemedFlowActionRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalSpacing = 6.dp,
                            ) {
                                val quickPresets = listOf(
                                    ParcelBudgetPreset.PARCEL_512,
                                    ParcelBudgetPreset.PARCEL_1024,
                                    ParcelBudgetPreset.PARCEL_2048,
                                    ParcelBudgetPreset.PARCEL_4096,
                                    ParcelBudgetPreset.PARCEL_FULL_REGION,
                                )
                                for (preset in quickPresets) {
                                    ThemedChip(
                                        selected = state.targetParcelBudget == preset.landImpactAllowance,
                                        onClick = {
                                            state.applyParcelBudgetPreset(preset)
                                            customBudgetInput = preset.landImpactAllowance.toString()
                                        },
                                        label = {
                                            Text(
                                                stringResource(
                                                    R.string.offline_build_budget_preset_label,
                                                    LocaleFormatters.formatInteger(preset.areaSqm),
                                                    preset.landImpactAllowance,
                                                ),
                                            )
                                        },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("offline_build_budget_preset_${preset.areaSqm}"),
                                    )
                                }
                            }
                            AdaptiveContentActionRow(
                                horizontalSpacing = 6.dp,
                                content = {
                                    ThemedTextField(
                                        value = customBudgetInput,
                                        onValueChange = { input ->
                                            customBudgetInput = input.filter { it.isDigit() }
                                        },
                                        label = { Text(stringResource(R.string.offline_build_budget_custom_label)) },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .preserveBuildStudioFocus()
                                            .testTag("offline_build_budget_custom_input"),
                                    )
                                },
                                actions = {
                                    val parsedCustomBudget = customBudgetInput.toIntOrNull()?.takeIf { it > 0 }
                                    ThemedButton(
                                        onClick = {
                                            if (parsedCustomBudget != null) {
                                                state.updateTargetParcelBudget(parsedCustomBudget)
                                            }
                                        },
                                        enabled = parsedCustomBudget != null,
                                        variant = ThemedButtonVariant.TONAL,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("offline_build_budget_apply_button"),
                                    ) {
                                        Text(stringResource(R.string.offline_build_budget_apply))
                                    }
                                    ThemedButton(
                                        onClick = {
                                            state.clearTargetParcelBudget()
                                            customBudgetInput = ""
                                        },
                                        enabled = state.targetParcelBudget != null,
                                        variant = ThemedButtonVariant.OUTLINED,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("offline_build_budget_clear_button"),
                                    ) {
                                        Text(stringResource(R.string.offline_build_budget_clear))
                                    }
                                },
                            )
                        }
                    }

                    // Shape preset chips for prim creation
                    ThemedFlowActionRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectableGroup(),
                        horizontalSpacing = 6.dp,
                    ) {
                        OfflinePrimShapePreset.entries.forEach { preset ->
                            ThemedChip(
                                selected = createPreset == preset,
                                onClick = { createPreset = preset },
                                label = { Text(stringResource(preset.labelRes)) },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("offline_build_create_preset_${preset.testTagSuffix}"),
                            )
                        }
                    }

                    // Scene prim lifecycle toolbar
                    ThemedFlowActionRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalSpacing = 8.dp,
                    ) {
                        ThemedButton(
                            onClick = {
                                val created = state.createPrim(preset = createPreset)
                                cameraState = cameraState.focusOn(
                                    center = created.position,
                                    radiusMeters = OfflineBuildStudioState.computePrimFocusRadius(created),
                                )
                                statusBanner = null
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_build_create_prim_button"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Add,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.offline_build_studio_create_prim))
                        }

                        ThemedButton(
                            onClick = { state.selectAll() },
                            enabled = prims.isNotEmpty(),
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_build_select_all_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SelectAll,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.offline_build_studio_select_all))
                        }

                        ThemedButton(
                            onClick = { showColladaExportDialog = true },
                            enabled = prims.isNotEmpty() && !isExportingCollada,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_build_export_dae_button"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Inventory.Archive,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.offline_build_collada_export_button))
                        }
                    }

                    ThemedHorizontalDivider()

                    // Project .pfs persistence toolbar (Open / Save / Recover)
                    val isProjectBusy = pfsWorking || persistenceState.isWorking
                    val showRecoverAction = controller != null && (
                        persistenceState.showRecoveryBanner ||
                            persistenceState.recoveryStatus.hasRecoveryData
                        )
                    if (showRecoverAction) {
                        ThemedInlineStatusBanner(
                            message = stringResource(R.string.offline_grid_pfs_recovery_available),
                            tone = StatusBadgeTone.WARNING,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("offline_build_pfs_recovery_banner"),
                        )
                    }
                    ThemedFlowActionRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalSpacing = 8.dp,
                    ) {
                        ThemedButton(
                            enabled = !isProjectBusy,
                            onClick = {
                                val _ = openPfsLauncher.safeLaunch(
                                    arrayOf("application/zip", "application/octet-stream", "*/*"),
                                ) {
                                    statusBanner = BuildStudioStatus(
                                        message = ctx.getString(R.string.picker_file_unavailable),
                                        isError = true,
                                    )
                                }
                            },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_build_pfs_open_button"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Inventory.FolderOpen,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.offline_grid_pfs_open_btn))
                        }

                        ThemedButton(
                            enabled = !isProjectBusy,
                            onClick = {
                                val _ = savePfsLauncher.safeLaunch("linkpoint-offline-studio.pfs") {
                                    statusBanner = BuildStudioStatus(
                                        message = ctx.getString(R.string.picker_file_unavailable),
                                        isError = true,
                                    )
                                }
                            },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_build_pfs_save_button"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Save,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.offline_grid_pfs_save_btn))
                        }

                        if (showRecoverAction) {
                            ThemedButton(
                                enabled = !isProjectBusy,
                                onClick = {
                                    pfsWorking = true
                                    statusBanner = null
                                    val _ = scope.launch {
                                        val result = runCatching { controller.recoverFromStore() }
                                        pfsWorking = false
                                        result.fold(
                                            onSuccess = { recovered ->
                                                val primCount = recovered.project?.prims?.size ?: 0
                                                statusBanner = BuildStudioStatus(
                                                    message = ctx.getString(
                                                        R.string.shell_dest_pfs_recovered,
                                                        primCount,
                                                        recovered.replayedJournalEntries.size,
                                                    ),
                                                    isError = false,
                                                )
                                            },
                                            onFailure = { err ->
                                                statusBanner = BuildStudioStatus(
                                                    message = ctx.getString(
                                                        R.string.shell_dest_pfs_failed,
                                                        err.message?.takeIf { it.isNotBlank() }
                                                            ?: ctx.getString(R.string.shell_dest_unknown_error),
                                                    ),
                                                    isError = true,
                                                )
                                            },
                                        )
                                    }
                                },
                                variant = ThemedButtonVariant.TONAL,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("offline_build_pfs_recover_button"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.ResetUndo,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.offline_grid_pfs_recover_btn))
                            }
                        }
                    }

                    ThemedHorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        val canDelete = state.selectedLocalIds.isNotEmpty()
                        ThemedButton(
                            onClick = {
                                val removed = state.deleteSelectedPrims()
                                statusBanner = null
                                if (removed > 0) {
                                    val deleteEntryId = state.nextUndoEntry?.id
                                    val message = resources.getQuantityString(
                                        R.plurals.offline_build_delete_snackbar_message,
                                        removed,
                                        removed,
                                    )
                                    val _ = scope.launch {
                                        val _ = showUndoSnackbar(
                                            hostState = snack,
                                            message = message,
                                        ) {
                                            val restored = deleteEntryId?.let(state::undoIfTopEntry)
                                            if (restored != null) {
                                                statusBanner = BuildStudioStatus(
                                                    message = formatOfflineHistoryStatus(
                                                        resources = resources,
                                                        entry = restored,
                                                        isRedo = false,
                                                    ),
                                                    isError = false,
                                                )
                                            }
                                        }
                                    }
                                }
                            },
                            enabled = canDelete,
                            variant = ThemedButtonVariant.OUTLINED,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error),
                            border = BorderStroke(1.dp, if (canDelete) cs.error else cs.outlineVariant),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_build_delete_prim_button"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Trash,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.offline_build_studio_delete))
                        }
                    }
                }
            }

            statusBanner?.let { banner ->
                ThemedInlineStatusBanner(
                    message = banner.message,
                    tone = if (banner.isError) StatusBadgeTone.ERROR else StatusBadgeTone.POSITIVE,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("offline_build_status_banner"),
                )
            }

            // Local scene prim selector strip
            if (prims.isEmpty()) {
                ThemedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("offline_build_empty_scene"),
                ) {
                    Text(
                        text = stringResource(R.string.offline_build_studio_empty_scene),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                    )
                }
            } else {
                ThemedFlowActionRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("offline_build_prim_list"),
                    horizontalSpacing = 6.dp,
                ) {
                    for (prim in prims) {
                        val isSelected = prim.localId in state.selectedLocalIds
                        val presetLabel = stringResource(OfflinePrimShapePreset.fromParams(prim.params).labelRes)
                        ThemedChip(
                            selected = isSelected,
                            onClick = { state.toggleSelectPrim(prim.localId) },
                            label = {
                                Text(
                                    text = "#${prim.localId} · $presetLabel",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_build_prim_chip_${prim.localId}"),
                        )
                    }
                }
            }

            // Sub-tabs: all 8 BuildStudioTab tabs backed by OfflineSceneBuildBackend
            ThemedFlowActionRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup()
                    .testTag("offline_build_subtabs"),
                horizontalSpacing = 8.dp,
            ) {
                for (tab in BuildStudioTab.entries) {
                    val tabLabel = when (tab) {
                        BuildStudioTab.CREATE -> stringResource(R.string.world_build_studio_tab_create)
                        BuildStudioTab.OBJECT -> stringResource(R.string.world_build_studio_tab_object)
                        BuildStudioTab.PERMISSIONS -> stringResource(R.string.world_build_studio_tab_perms)
                        BuildStudioTab.SHAPE -> stringResource(R.string.world_build_studio_tab_shape)
                        BuildStudioTab.TEXTURE -> stringResource(R.string.world_build_studio_tab_texture)
                        BuildStudioTab.CONTENTS -> stringResource(R.string.world_build_studio_tab_contents)
                        BuildStudioTab.FEATURES -> stringResource(R.string.world_build_studio_tab_features)
                        BuildStudioTab.ALIGN -> stringResource(R.string.world_build_studio_tab_align)
                    }
                    ThemedHudChip(
                        label = tabLabel,
                        selected = activeTab == tab,
                        role = Role.Tab,
                        onClick = { activeTab = tab },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("offline_build_tab_${tab.name.lowercase()}"),
                    )
                }
            }

            ThemedHorizontalDivider()

            when (activeTab) {
                BuildStudioTab.CREATE -> BuildStudioCreateTab(
                    backend = backend,
                    selectedObject = selectedPrim,
                    rlvaAllowsRez = true,
                    multiSelectEnabled = state.selectedLocalIds.size > 1,
                    canLink = state.selectedLocalIds.size >= 2,
                    effectiveSelectedIds = state.selectedLocalIds.toList(),
                    rootLocalId = state.primarySelectedId,
                    onToggleMultiSelect = {
                        if (state.selectedLocalIds.size > 1) {
                            state.primarySelectedId?.let { state.selectPrim(it) }
                        } else {
                            state.selectAll()
                        }
                    },
                    onClearMultiSelect = {
                        state.primarySelectedId?.let { state.selectPrim(it) }
                    },
                    onLinkSelected = {
                        val distinct = state.selectedLocalIds.distinct()
                        if (distinct.size >= 2) {
                            state.selectPrim(distinct.last())
                        }
                    },
                    onRequestDelete = {
                        val _ = state.deleteSelectedPrims()
                    },
                    onOpenRezStudioPlan = {},
                    onStatus = setStatus,
                )

                BuildStudioTab.OBJECT -> OfflineBuildObjectPanel(
                    state = state,
                    prim = selectedPrim,
                    onOpenGridOptions = { showGridOptionsDialog = true },
                )

                BuildStudioTab.PERMISSIONS -> if (selectedPrim != null) {
                    BuildStudioPermissionsTab(
                        backend = backend,
                        selectedObject = selectedPrim,
                        inspectInfo = state.inspectInfoFor(selectedPrim.localId),
                        groups = emptyList(),
                        knownNames = emptyMap(),
                        onOpenGroupPicker = {},
                        onOpenDeedConfirm = {},
                        onStatus = setStatus,
                    )
                }

                BuildStudioTab.SHAPE -> if (selectedPrim != null) {
                    var offlineShapeParams by remember(selectedPrim.localId, state.revision) {
                        mutableStateOf(selectedPrim.params)
                    }
                    BuildStudioShapeTab(
                        backend = backend,
                        selectedObject = selectedPrim,
                        shapeParams = offlineShapeParams,
                        onShapeParamsChange = { offlineShapeParams = it },
                        onRecordShapeEdit = {},
                        onStatus = setStatus,
                    )
                }

                BuildStudioTab.TEXTURE -> OfflineBuildTexturePanel(
                    state = state,
                    backend = backend,
                    prim = selectedPrim,
                    textureStore = effectiveTextureStore,
                    host = host,
                    assetDisplayNames = assetDisplayNames,
                    offlineBaseMaterialLookup = resolvedOfflineBaseMaterialLookup,
                    onOpenAssetPicker = openOfflineAssetPicker,
                    onStatus = setStatus,
                )

                BuildStudioTab.CONTENTS -> if (selectedPrim != null) {
                    val offlineItems = state.taskInventoryFor(selectedPrim.localId)
                    BuildStudioContentsTab(
                        backend = backend,
                        selectedObject = selectedPrim,
                        inspectInfo = state.inspectInfoFor(selectedPrim.localId),
                        items = offlineItems,
                        loadState = TaskInventoryLoadState.Loaded(offlineItems),
                        scriptStatusMap = emptyMap(),
                        onRequestDeleteItem = { item ->
                            val objId = selectedPrim.fullId ?: return@BuildStudioContentsTab
                            if (backend.removeTaskInventoryItem(selectedPrim.localId, objId, item.itemId) {
                                    setStatus(it, true)
                                }
                            ) {
                                setStatus(
                                    resources.getString(R.string.world_build_studio_status_removed_item, item.name),
                                    false,
                                )
                            }
                        },
                        onStatus = setStatus,
                    )
                }

                BuildStudioTab.FEATURES -> if (selectedPrim != null) {
                    BuildStudioFeaturesTab(
                        backend = backend,
                        selectedObject = selectedPrim,
                        inspectInfo = state.inspectInfoFor(selectedPrim.localId),
                        assetDisplayNames = assetDisplayNames,
                        capabilities = emptyMap(),
                        onOpenAssetPicker = openOfflineAssetPicker,
                        onStatus = setStatus,
                    )
                }

                BuildStudioTab.ALIGN -> BuildStudioAlignTab(
                    promotedRoots = promotedRoots,
                    anchorRootId = anchorRootId,
                    isConnected = backend.canMutate,
                    onExecuteAlign = { mode, axis, edge, anchorToRoot ->
                        val descriptor = formatAlignAxisDescriptor(resources, mode, axis, edge)
                        val outcome = backend.applyAlign(
                            selectedLocalIds = state.selectedLocalIds.toList(),
                            mode = mode,
                            axis = axis,
                            edge = edge,
                            anchorToLastRoot = anchorToRoot,
                            onError = { setStatus(it, true) },
                        )
                        statusBanner = if (outcome.moves.isEmpty()) {
                            BuildStudioStatus(
                                message = resources.getString(R.string.world_build_align_already_aligned),
                                isError = false,
                            )
                        } else {
                            BuildStudioStatus(
                                message = formatAlignResultMessage(
                                    resources = resources,
                                    mode = mode,
                                    movedCount = outcome.moves.size,
                                    skippedCount = outcome.skippedLockedCount,
                                    axisDescriptor = descriptor,
                                ),
                                isError = false,
                            )
                        }
                    },
                )
            }
        }
    }

    val posture = LocalWindowPosture.current
    val windowLayoutClass = LocalWindowLayoutClass.current
    val splitSelection = LocalNonWorldSplitSelection.current
    val composeDensity = LocalDensity.current
    val windowContainerSize = LocalWindowInfo.current.containerSize
    var containerOriginInWindow by remember { mutableStateOf(Offset.Zero) }
    var containerSizePx by remember { mutableStateOf(IntSize.Zero) }

    val effectiveWidthPx = if (containerSizePx.width > 0) {
        containerSizePx.width.toFloat()
    } else {
        windowContainerSize.width.toFloat()
    }
    val effectiveHeightPx = if (containerSizePx.height > 0) {
        containerSizePx.height.toFloat()
    } else {
        windowContainerSize.height.toFloat()
    }
    val maxWidthDp = with(composeDensity) { effectiveWidthPx.toDp().value }
    val splitMode = resolveOfflineBuildStudioSplitMode(
        maxWidthDp = maxWidthDp,
        posture = posture,
        windowLayoutClass = windowLayoutClass,
        splitSelection = splitSelection,
    )
    val fillViewportHeight = splitMode != SplitCockpitMode.NONE
    val focusCoordinator = remember { BuildStudioFocusCoordinator() }
    var lastSettledSplitMode by remember { mutableStateOf(splitMode) }
    if (lastSettledSplitMode != splitMode) {
        focusCoordinator.isLayoutTransitioning = true
    }
    LaunchedEffect(splitMode) {
        if (lastSettledSplitMode != splitMode) {
            val _ = runCatching { focusCoordinator.activeFocusRequester?.requestFocus() }
            lastSettledSplitMode = splitMode
            focusCoordinator.isLayoutTransitioning = false
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                containerOriginInWindow = coords.positionInWindow()
                if (containerSizePx != coords.size) {
                    containerSizePx = coords.size
                }
            }
            .testTag("offline_build_studio_screen"),
    ) {
        CompositionLocalProvider(LocalBuildStudioFocusCoordinator provides focusCoordinator) {
            FoldableTwoPaneScaffold(
                splitMode = splitMode,
                posture = posture,
                containerOriginInWindow = containerOriginInWindow,
                containerWidthPx = effectiveWidthPx,
                containerHeightPx = effectiveHeightPx,
                modifier = Modifier.testTag(
                    if (splitMode == SplitCockpitMode.NONE) {
                        "offline_build_split_compact"
                    } else {
                        "offline_build_split_expanded"
                    },
                ),
                primaryWeight = 1.05f,
                secondaryWeight = 0.95f,
                stackVerticallyWhenCompact = true,
                compactVerticalSpacing = density.listSpacing,
                primaryContent = { paneModifier ->
                    viewportPane(paneModifier, fillViewportHeight)
                },
                secondaryContent = { paneModifier ->
                    inspectorPane(paneModifier)
                },
            )
        }
        if (hostSnack == null) {
            LinkpointSnackbarHost(
                hostState = fallbackSnack,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }

    activeAssetPicker?.let { pickerReq ->
        LocalTexturePickerSheet(
            textureStore = effectiveLocalAssetStore,
            onApplyLocalTexture = { entry ->
                pickerReq.onPicked(entry.id, entry.displayName)
                state.notifySceneVersionChanged()
                true
            },
            onPromoteToUpload = {
                setStatus(backend.disconnectedMessage, true)
            },
            onDismiss = { activeAssetPicker = null },
            host = host,
        )
    }
}

internal fun resolveOfflineBuildStudioSplitMode(
    maxWidthDp: Float,
    posture: WindowPostureState,
    windowLayoutClass: WindowLayoutClass = WindowLayoutClass.DEFAULT,
    splitSelection: NonWorldSplitSelectionState? = null,
): SplitCockpitMode = when {
    splitSelection?.isSplitDetailPaneActive == true -> SplitCockpitMode.NONE
    posture.isTabletop -> SplitCockpitMode.TABLETOP
    posture.isBook -> SplitCockpitMode.BOOK
    windowLayoutClass.canUseInternalTwoPaneSplit(maxWidthDp.dp, splitSelection) -> SplitCockpitMode.WIDE_HORIZONTAL
    else -> SplitCockpitMode.NONE
}

private class BuildStudioFocusCoordinator {
    var activeFocusRequester: FocusRequester? = null
    var isLayoutTransitioning: Boolean = false
}

private val LocalBuildStudioFocusCoordinator = compositionLocalOf<BuildStudioFocusCoordinator?> { null }

@Composable
private fun Modifier.preserveBuildStudioFocus(): Modifier {
    val coordinator = LocalBuildStudioFocusCoordinator.current ?: return this
    val requester = remember { FocusRequester() }
    DisposableEffect(coordinator, requester) {
        onDispose {
            if (coordinator.activeFocusRequester === requester) {
                coordinator.activeFocusRequester = null
            }
        }
    }
    return this
        .focusRequester(requester)
        .onFocusChanged { focusState ->
            if (focusState.isFocused) {
                coordinator.activeFocusRequester = requester
            } else if (coordinator.activeFocusRequester === requester && !coordinator.isLayoutTransitioning) {
                coordinator.activeFocusRequester = null
            }
        }
}

private fun buildStudioLightingPresetLabelRes(preset: DressingRoomLightingPreset): Int = when (preset) {
    DressingRoomLightingPreset.SOFT_STUDIO -> R.string.offline_dressing_room_light_soft_studio
    DressingRoomLightingPreset.WARM_PORTRAIT -> R.string.offline_dressing_room_light_warm_portrait
    DressingRoomLightingPreset.RIM_DRAMA -> R.string.offline_dressing_room_light_rim_drama
    DressingRoomLightingPreset.NEUTRAL_DAYLIGHT -> R.string.offline_dressing_room_light_neutral_daylight
}

@Composable
private fun OfflineBuildViewportFallbackCard(
    primCount: Int,
    selectedCount: Int,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    ThemedCard(
        modifier = Modifier
            .fillMaxSize()
            .testTag("offline_build_viewport_fallback_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(density.cardPadding),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = stringResource(R.string.offline_build_studio_viewport_fallback_title),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.offline_build_studio_viewport_fallback_body),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = pluralStringResource(
                    R.plurals.offline_build_studio_prim_count,
                    primCount,
                    primCount,
                    selectedCount,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = cs.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun OfflineBuildViewportControlBar(
    hasSelection: Boolean,
    lightingPreset: DressingRoomLightingPreset,
    is2DMode: Boolean,
    onResetCamera: () -> Unit,
    onFocusSelection: () -> Unit,
    onSelectLightingPreset: (DressingRoomLightingPreset) -> Unit,
    onToggle2DMode: () -> Unit,
    canInspectInAr: Boolean = false,
    onInspectInAr: (() -> Unit)? = null,
) {
    var lightingMenuExpanded by remember { mutableStateOf(false) }
    val resetCd = stringResource(R.string.offline_build_studio_viewport_reset_cd)
    val focusCd = stringResource(R.string.offline_build_studio_viewport_focus_cd)
    val lightingCd = stringResource(R.string.offline_build_studio_viewport_lighting_cd)
    val inspectArCd = stringResource(R.string.ar_inspector_launch_build_studio_cd)
    val toggleModeCd = stringResource(
        if (is2DMode) {
            R.string.offline_build_studio_viewport_mode_3d_cd
        } else {
            R.string.offline_build_studio_viewport_mode_2d_cd
        },
    )

    ThemedFlowActionRow(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("offline_build_viewport_controls"),
        horizontalSpacing = 6.dp,
    ) {
        ThemedHudChip(
            label = stringResource(R.string.offline_build_studio_viewport_reset),
            icon = LinkpointIcons.Action.Refresh,
            selected = false,
            onClick = onResetCamera,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .semantics { contentDescription = resetCd }
                .testTag("offline_build_viewport_reset_camera"),
        )
        ThemedHudChip(
            label = stringResource(R.string.offline_build_studio_viewport_focus),
            icon = LinkpointIcons.World.TargetCrosshair,
            selected = false,
            enabled = hasSelection,
            onClick = onFocusSelection,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .semantics { contentDescription = focusCd }
                .testTag("offline_build_viewport_focus_selection"),
        )
        Box {
            ThemedHudChip(
                label = stringResource(buildStudioLightingPresetLabelRes(lightingPreset)),
                icon = LinkpointIcons.World.EnvironmentSun,
                selected = lightingMenuExpanded,
                onClick = { lightingMenuExpanded = true },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics { contentDescription = lightingCd }
                    .testTag("offline_build_viewport_lighting_preset"),
            )
            ThemedDropdownMenu(
                expanded = lightingMenuExpanded,
                onDismissRequest = { lightingMenuExpanded = false },
            ) {
                DressingRoomLightingPreset.entries.forEach { preset ->
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(buildStudioLightingPresetLabelRes(preset))) },
                        onClick = {
                            onSelectLightingPreset(preset)
                            lightingMenuExpanded = false
                        },
                        modifier = Modifier.testTag("offline_build_viewport_lighting_${preset.name.lowercase()}"),
                    )
                }
            }
        }
        ThemedHudChip(
            label = stringResource(
                if (is2DMode) {
                    R.string.offline_build_studio_viewport_mode_2d
                } else {
                    R.string.offline_build_studio_viewport_mode_3d
                },
            ),
            icon = LinkpointIcons.Layout.Layers,
            selected = !is2DMode,
            onClick = onToggle2DMode,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .semantics { contentDescription = toggleModeCd }
                .testTag("offline_build_viewport_toggle_mode"),
        )
        if (onInspectInAr != null) {
            ThemedHudChip(
                label = stringResource(R.string.ar_inspector_launch_build_studio),
                icon = LinkpointIcons.Media.Camera,
                selected = false,
                enabled = canInspectInAr,
                onClick = onInspectInAr,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics { contentDescription = inspectArCd }
                    .testTag("offline_build_viewport_inspect_ar"),
            )
        }
    }
}

@Composable
private fun OfflineColladaExportDialog(
    allPrims: List<SimObject>,
    selectedLocalIds: List<Long>,
    isExporting: Boolean,
    onDismiss: () -> Unit,
    onConfirmExport: (
        targetPrims: List<SimObject>,
        format: OfflineColladaExportFormat,
        policy: PrimToColladaExporter.FaceLimitPolicy,
    ) -> Unit,
) {
    val selectedSet = remember(selectedLocalIds) { selectedLocalIds.toHashSet() }
    val selectedPrimsCount = remember(allPrims, selectedSet) {
        allPrims.count { it.localId in selectedSet }
    }
    var exportScope by rememberSaveable(selectedPrimsCount > 0) {
        mutableStateOf(
            if (selectedPrimsCount > 0) {
                OfflineColladaExportScope.SELECTED
            } else {
                OfflineColladaExportScope.ALL_SCENE
            },
        )
    }
    var exportFormat by rememberSaveable {
        mutableStateOf(OfflineColladaExportFormat.SINGLE_DAE)
    }
    var faceLimitPolicy by rememberSaveable {
        mutableStateOf(PrimToColladaExporter.FaceLimitPolicy.FAIL)
    }

    val targetPrims = remember(allPrims, selectedLocalIds, exportScope) {
        OfflineColladaExportHelper.resolveExportPrims(
            allPrims = allPrims,
            selectedLocalIds = selectedLocalIds,
            scope = exportScope,
        )
    }
    val faceLimitWarnings = remember(targetPrims) {
        OfflineColladaExportHelper.inspectFaceLimitWarnings(targetPrims)
    }

    ThemedDialog(
        title = stringResource(R.string.offline_build_collada_dialog_title),
        subtitle = stringResource(R.string.offline_build_collada_dialog_subtitle),
        onDismissRequest = onDismiss,
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_build_collada_cancel"),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = { onConfirmExport(targetPrims, exportFormat, faceLimitPolicy) },
                enabled = targetPrims.isNotEmpty() && !isExporting,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_build_collada_confirm"),
            ) {
                Text(stringResource(R.string.offline_build_collada_confirm_export))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("offline_build_collada_dialog"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ThemedSectionTitle(stringResource(R.string.offline_build_collada_scope_title))
            ThemedFlowActionRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                horizontalSpacing = 6.dp,
            ) {
                ThemedChip(
                    selected = exportScope == OfflineColladaExportScope.SELECTED,
                    enabled = selectedPrimsCount > 0,
                    onClick = { exportScope = OfflineColladaExportScope.SELECTED },
                    label = {
                        Text(stringResource(R.string.offline_build_collada_scope_selected, selectedPrimsCount))
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_collada_scope_selected"),
                )
                ThemedChip(
                    selected = exportScope == OfflineColladaExportScope.ALL_SCENE,
                    onClick = { exportScope = OfflineColladaExportScope.ALL_SCENE },
                    label = {
                        Text(stringResource(R.string.offline_build_collada_scope_all, allPrims.size))
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_collada_scope_all"),
                )
            }

            ThemedSectionTitle(stringResource(R.string.offline_build_collada_format_title))
            ThemedFlowActionRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                horizontalSpacing = 6.dp,
            ) {
                ThemedChip(
                    selected = exportFormat == OfflineColladaExportFormat.SINGLE_DAE,
                    onClick = { exportFormat = OfflineColladaExportFormat.SINGLE_DAE },
                    label = { Text(stringResource(R.string.offline_build_collada_format_single_dae)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_collada_format_dae"),
                )
                ThemedChip(
                    selected = exportFormat == OfflineColladaExportFormat.LOD_ZIP_PACKAGE,
                    onClick = { exportFormat = OfflineColladaExportFormat.LOD_ZIP_PACKAGE },
                    label = { Text(stringResource(R.string.offline_build_collada_format_lod_zip)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_collada_format_lod_zip"),
                )
            }

            ThemedSectionTitle(stringResource(R.string.offline_build_collada_face_policy_title))
            ThemedFlowActionRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                horizontalSpacing = 6.dp,
            ) {
                ThemedChip(
                    selected = faceLimitPolicy == PrimToColladaExporter.FaceLimitPolicy.FAIL,
                    onClick = { faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.FAIL },
                    label = { Text(stringResource(R.string.offline_build_collada_policy_fail)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_collada_policy_fail"),
                )
                ThemedChip(
                    selected = faceLimitPolicy == PrimToColladaExporter.FaceLimitPolicy.SPLIT_MESHES,
                    onClick = { faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.SPLIT_MESHES },
                    label = { Text(stringResource(R.string.offline_build_collada_policy_split)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_collada_policy_split"),
                )
                ThemedChip(
                    selected = faceLimitPolicy == PrimToColladaExporter.FaceLimitPolicy.REMAP_EXCESS_FACES,
                    onClick = { faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.REMAP_EXCESS_FACES },
                    label = { Text(stringResource(R.string.offline_build_collada_policy_remap)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_collada_policy_remap"),
                )
            }

            if (faceLimitWarnings.isNotEmpty()) {
                ThemedInlineStatusBanner(
                    message = faceLimitWarnings.joinToString("\n"),
                    tone = StatusBadgeTone.WARNING,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("offline_build_collada_face_warning"),
                )
            }
        }
    }
}

@Composable
private fun OfflineBuildObjectPanel(
    state: OfflineBuildStudioState,
    prim: SimObject?,
    onOpenGridOptions: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val precision = state.gridSettings.decimalPrecision

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("offline_build_object_panel"),
        verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
    ) {
        BuildStudioGridFrameBar(
            settings = state.gridSettings,
            referenceCandidates = state.referenceCandidates(),
            selectedReferenceLocalId = state.referenceLocalId,
            enabled = true,
            onSelectFrame = state::selectCoordinateFrame,
            onToggleSnap = state::toggleSnap,
            onSelectReferenceLocalId = state::selectReferenceLocalId,
            onOpenGridOptions = onOpenGridOptions,
        )

        if (prim == null) {
            return
        }

        // Position section with frame-aware +/- nudges and editable X/Y/Z fields
        OfflineVec3TransformSection(
            title = stringResource(R.string.offline_build_studio_position_section),
            value = prim.position,
            precision = precision,
            key = prim.localId to state.revision,
            tagPrefix = "offline_build_pos",
            onApply = { next -> val _ = state.updatePosition(prim.localId, next) },
            onNudge = { axis, dir -> val _ = state.nudgePosition(prim.localId, axis, dir) },
        )

        // Rotation (Euler degrees) section
        val euler = prim.rotation.toEulerDegrees()
        OfflineVec3TransformSection(
            title = stringResource(R.string.world_build_studio_rotation_section),
            value = euler,
            precision = precision,
            key = prim.localId to state.revision,
            tagPrefix = "offline_build_rot",
            onApply = { next -> val _ = state.updateRotationEuler(prim.localId, next) },
            onNudge = null,
        )

        // Scale section + stretch toggles
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OfflineVec3TransformSection(
                title = stringResource(R.string.world_build_studio_size_section),
                value = prim.scale,
                precision = precision,
                key = prim.localId to state.revision,
                tagPrefix = "offline_build_scale",
                onApply = { next -> val _ = state.updateScale(prim.localId, next) },
                onNudge = null,
            )
            BuildStudioSizeStretchToggles(
                stretchBothSides = state.gridSettings.stretchBothSides,
                stretchTextures = state.gridSettings.stretchTextures,
                enabled = true,
                onToggleBothSides = state::toggleStretchBothSides,
                onToggleStretchTextures = state::toggleStretchTextures,
            )
        }

        // Basic shape parameters section
        ThemedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ThemedSectionTitle(stringResource(R.string.world_build_studio_tab_shape))
                val activePreset = OfflinePrimShapePreset.fromParams(prim.params)
                ThemedFlowActionRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    horizontalSpacing = 6.dp,
                ) {
                    OfflinePrimShapePreset.entries.forEach { preset ->
                        ThemedChip(
                            selected = activePreset == preset,
                            onClick = { val _ = state.updateShapePreset(prim.localId, preset) },
                            label = { Text(stringResource(preset.labelRes)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_build_shape_${preset.testTagSuffix}"),
                        )
                    }
                }

                ThemedLabeledSlider(
                    label = stringResource(R.string.world_build_studio_hollow),
                    value = prim.params.profileHollow,
                    valueRange = 0f..0.95f,
                    unit = SliderValueUnit.PERCENT,
                    onValueChange = { v ->
                        val _ = state.updatePrimParams(prim.localId) { it.copy(profileHollow = v) }
                    },
                    testTagPrefix = "offline_build_shape_hollow",
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_build_studio_twist),
                    value = prim.params.twist,
                    valueRange = -1f..1f,
                    valueFormatter = { LocaleFormatters.formatTrimmedDecimal(it.toDouble(), 2) },
                    onValueChange = { v ->
                        val _ = state.updatePrimParams(prim.localId) { it.copy(twist = v) }
                    },
                    testTagPrefix = "offline_build_shape_twist",
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_build_studio_taper_x),
                    value = prim.params.taperX,
                    valueRange = -1f..1f,
                    valueFormatter = { LocaleFormatters.formatTrimmedDecimal(it.toDouble(), 2) },
                    onValueChange = { v ->
                        val _ = state.updatePrimParams(prim.localId) { it.copy(taperX = v) }
                    },
                    testTagPrefix = "offline_build_shape_taper_x",
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_build_studio_taper_y),
                    value = prim.params.taperY,
                    valueRange = -1f..1f,
                    valueFormatter = { LocaleFormatters.formatTrimmedDecimal(it.toDouble(), 2) },
                    onValueChange = { v ->
                        val _ = state.updatePrimParams(prim.localId) { it.copy(taperY = v) }
                    },
                    testTagPrefix = "offline_build_shape_taper_y",
                )
            }
        }
    }
}

@Composable
private fun OfflineVec3TransformSection(
    title: String,
    value: Vec3,
    precision: Int,
    key: Any,
    tagPrefix: String,
    onApply: (Vec3) -> Unit,
    onNudge: ((TransformAxis, Int) -> Unit)?,
) {
    val density = LocalLinkpointLook.current.densityTokens
    var xText by remember(key, precision) {
        mutableStateOf(LocaleFormatters.formatTrimmedDecimal(value.x.toDouble(), precision))
    }
    var yText by remember(key, precision) {
        mutableStateOf(LocaleFormatters.formatTrimmedDecimal(value.y.toDouble(), precision))
    }
    var zText by remember(key, precision) {
        mutableStateOf(LocaleFormatters.formatTrimmedDecimal(value.z.toDouble(), precision))
    }

    ThemedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedSectionTitle(title)
            AdaptiveCoordinateInputGroup(
                spacing = 6.dp,
                xField = { fieldModifier ->
                    ThemedTextField(
                        value = xText,
                        onValueChange = { xText = it },
                        label = { Text("X") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = fieldModifier
                            .preserveBuildStudioFocus()
                            .testTag("${tagPrefix}_x"),
                    )
                },
                yField = { fieldModifier ->
                    ThemedTextField(
                        value = yText,
                        onValueChange = { yText = it },
                        label = { Text("Y") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = fieldModifier
                            .preserveBuildStudioFocus()
                            .testTag("${tagPrefix}_y"),
                    )
                },
                zField = { fieldModifier ->
                    ThemedTextField(
                        value = zText,
                        onValueChange = { zText = it },
                        label = { Text("Z") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = fieldModifier
                            .preserveBuildStudioFocus()
                            .testTag("${tagPrefix}_z"),
                    )
                },
            )

            if (onNudge != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TransformAxis.entries.forEach { axis ->
                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ThemedIconButton(
                                onClick = { onNudge(axis, -1) },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("${tagPrefix}_nudge_${axis.name.lowercase()}_minus"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Decrease,
                                    contentDescription = "-${axis.name}",
                                )
                            }
                            ThemedIconButton(
                                onClick = { onNudge(axis, +1) },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("${tagPrefix}_nudge_${axis.name.lowercase()}_plus"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Add,
                                    contentDescription = "+${axis.name}",
                                )
                            }
                        }
                    }
                }
            }

            ThemedButton(
                onClick = {
                    val nx = LocaleFormatters.parseDecimalFloat(xText) ?: value.x
                    val ny = LocaleFormatters.parseDecimalFloat(yText) ?: value.y
                    val nz = LocaleFormatters.parseDecimalFloat(zText) ?: value.z
                    onApply(Vec3(nx, ny, nz))
                },
                variant = ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("${tagPrefix}_apply"),
            ) {
                Text(stringResource(R.string.world_build_studio_apply_transform))
            }
        }
    }
}

@Composable
private fun OfflineBuildTexturePanel(
    state: OfflineBuildStudioState,
    backend: BuildMutationBackend,
    prim: SimObject?,
    textureStore: LocalTextureStore? = null,
    host: ViewerHost? = null,
    assetDisplayNames: Map<UUID, String> = emptyMap(),
    offlineBaseMaterialLookup: (suspend (UUID) -> GltfMaterial?)? = null,
    onOpenAssetPicker: (assetType: Int, title: String, onPicked: (UUID, String) -> Unit) -> Unit = { _, _, _ -> },
    onStatus: (String, Boolean) -> Unit = { _, _ -> },
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val _ = state.revision
    val resources = LocalContext.current.resources
    if (prim == null) {
        return
    }
    val faceCount = prim.resolvedFaceCount()
    val face = state.inspectFaceAppearance(prim)
    val rotDeg = BuildStudioTextureLogic.radiansToNormalizedDegrees(face.rotation)
    val localTextureEntries by if (textureStore != null) {
        textureStore.activeEntries.collectAsStateWithLifecycle()
    } else {
        remember { mutableStateOf(emptyList()) }
    }
    var textureMode by remember(prim.localId) { mutableStateOf(TextureEditMode.LEGACY) }
    val offlineExtendedFields = remember(prim.localId, state.revision) {
        createBuildStudioExtendedFields(
            restoredSnapshot = null,
            baselineObject = prim,
            inspectInfo = state.inspectInfoFor(prim.localId),
        )
    }

    var showLocalTexturePicker by remember { mutableStateOf(false) }
    var repeatUText by remember(prim.localId, state.selectedFaceIndex, state.revision) {
        mutableStateOf(LocaleFormatters.formatTrimmedDecimal(face.repeatU.toDouble(), 3))
    }
    var repeatVText by remember(prim.localId, state.selectedFaceIndex, state.revision) {
        mutableStateOf(LocaleFormatters.formatTrimmedDecimal(face.repeatV.toDouble(), 3))
    }
    var offsetUText by remember(prim.localId, state.selectedFaceIndex, state.revision) {
        mutableStateOf(LocaleFormatters.formatTrimmedDecimal(face.offsetU.toDouble(), 3))
    }
    var offsetVText by remember(prim.localId, state.selectedFaceIndex, state.revision) {
        mutableStateOf(LocaleFormatters.formatTrimmedDecimal(face.offsetV.toDouble(), 3))
    }
    var bumpMenuExpanded by remember { mutableStateOf(false) }

    if (showLocalTexturePicker && textureStore != null) {
        LocalTexturePickerSheet(
            textureStore = textureStore,
            onApplyLocalTexture = { entry ->
                val updated = state.updateFaceAppearance(prim.localId) {
                    it.copy(textureId = entry.id)
                }
                if (updated != null) {
                    onStatus(
                        resources.getString(
                            R.string.world_build_studio_local_texture_applied_status,
                            entry.displayName,
                        ),
                        false,
                    )
                    true
                } else {
                    onStatus(
                        resources.getString(R.string.world_build_studio_local_texture_apply_failed),
                        true,
                    )
                    false
                }
            },
            onPromoteToUpload = { id ->
                if (host != null) {
                    val _ = host.promoteLocalTextureToUpload(id)
                }
            },
            onDismiss = { showLocalTexturePicker = false },
            host = host,
        )
    }

    val matchedLocalEntry = remember(face.textureId, localTextureEntries) {
        localTextureEntries.firstOrNull { it.id == face.textureId }
    }
    val textureDisplayLabel = when {
        matchedLocalEntry != null -> matchedLocalEntry.displayName
        face.textureId == FaceAppearance.BLANK_ID -> stringResource(R.string.offline_build_studio_blank_texture)
        LocalTextureRegistry.isLocalTextureId(face.textureId) -> "Local ${face.textureId.toString().take(8)}"
        else -> face.textureId.toString().take(8)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("offline_build_texture_panel"),
        verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
    ) {
        // Face selector
        ThemedFlowActionRow(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .testTag("offline_build_face_selector"),
            horizontalSpacing = 6.dp,
        ) {
            ThemedChip(
                selected = state.selectedFaceIndex < 0,
                onClick = { state.selectFace(OfflineBuildStudioState.ALL_FACES_INDEX) },
                label = { Text(stringResource(R.string.world_build_studio_all_faces)) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_build_face_all"),
            )
            for (idx in 0 until faceCount) {
                ThemedChip(
                    selected = state.selectedFaceIndex == idx,
                    onClick = { state.selectFace(idx) },
                    label = { Text(stringResource(R.string.world_build_studio_face_indexed, idx)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_face_$idx"),
                )
            }
        }

        TextureModeToggle(
            mode = textureMode,
            onModeChange = { textureMode = it },
        )

        if (textureMode == TextureEditMode.PBR) {
            BuildStudioPbrSection(
                backend = backend,
                liveObject = prim,
                faceIdx = state.selectedFaceIndex,
                faceCount = faceCount,
                sceneVersion = backend.sceneVersion,
                capabilities = emptyMap(),
                assetDisplayNames = assetDisplayNames,
                host = host,
                offlineBaseMaterialLookup = offlineBaseMaterialLookup,
                onOpenAssetPicker = onOpenAssetPicker,
                onStatus = onStatus,
                onSceneVersionRefresh = { state.notifySceneVersionChanged() },
            )
            return
        }

        if (textureMode == TextureEditMode.MEDIA) {
            BuildStudioMediaSection(
                backend = backend,
                liveObject = prim,
                faceIdx = state.selectedFaceIndex,
                faceCount = faceCount,
                textureEntry = offlineExtendedFields.textureSnapshot.toTextureEntry(),
                capabilities = emptyMap(),
                canModifyObject = true,
                readOnlyMsg = stringResource(R.string.world_build_studio_features_read_only),
                onTextureEntryUpdated = { _, updatedTe ->
                    val _ = backend.updateObjectTextureEntry(prim.localId, updatedTe) { onStatus(it, true) }
                },
                onStatus = onStatus,
                onSceneVersionRefresh = { state.notifySceneVersionChanged() },
            )
            return
        }

        // Local texture picker & current face texture summary
        ThemedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.offline_build_studio_texture_label, textureDisplayLabel),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("offline_build_texture_current_label"),
                )
                ThemedFlowActionRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = 8.dp,
                ) {
                    ThemedButton(
                        enabled = textureStore != null,
                        onClick = { showLocalTexturePicker = true },
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("offline_build_pick_local_texture_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Inventory.Texture,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.world_build_studio_local_texture))
                    }
                    if (face.textureId != FaceAppearance.BLANK_ID) {
                        ThemedButton(
                            onClick = {
                                val _ = state.updateFaceAppearance(prim.localId) {
                                    it.copy(textureId = FaceAppearance.BLANK_ID)
                                }
                            },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_build_clear_texture_button"),
                        ) {
                            Text(stringResource(R.string.offline_build_studio_clear_texture))
                        }
                    }
                }
            }
        }

        // Tint RGBA + Glow + Fullbright
        ThemedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_build_studio_pbr_red),
                    value = face.color.getOrElse(0) { 1f },
                    valueRange = 0f..1f,
                    unit = SliderValueUnit.PERCENT,
                    onValueChange = { r ->
                        val _ = state.updateFaceAppearance(prim.localId) {
                            it.copy(color = floatArrayOf(r, it.color[1], it.color[2], it.color[3]))
                        }
                    },
                    testTagPrefix = "offline_build_tint_r",
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_build_studio_pbr_green),
                    value = face.color.getOrElse(1) { 1f },
                    valueRange = 0f..1f,
                    unit = SliderValueUnit.PERCENT,
                    onValueChange = { g ->
                        val _ = state.updateFaceAppearance(prim.localId) {
                            it.copy(color = floatArrayOf(it.color[0], g, it.color[2], it.color[3]))
                        }
                    },
                    testTagPrefix = "offline_build_tint_g",
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_build_studio_pbr_blue),
                    value = face.color.getOrElse(2) { 1f },
                    valueRange = 0f..1f,
                    unit = SliderValueUnit.PERCENT,
                    onValueChange = { b ->
                        val _ = state.updateFaceAppearance(prim.localId) {
                            it.copy(color = floatArrayOf(it.color[0], it.color[1], b, it.color[3]))
                        }
                    },
                    testTagPrefix = "offline_build_tint_b",
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.offline_build_studio_alpha),
                    value = face.color.getOrElse(3) { 1f },
                    valueRange = 0f..1f,
                    unit = SliderValueUnit.PERCENT,
                    onValueChange = { a ->
                        val _ = state.updateFaceAppearance(prim.localId) {
                            it.copy(color = floatArrayOf(it.color[0], it.color[1], it.color[2], a))
                        }
                    },
                    testTagPrefix = "offline_build_tint_a",
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_build_studio_glow),
                    value = face.glow,
                    valueRange = 0f..1f,
                    unit = SliderValueUnit.PERCENT,
                    onValueChange = { g ->
                        val _ = state.updateFaceAppearance(prim.localId) { it.copy(glow = g) }
                    },
                    testTagPrefix = "offline_build_glow",
                )
                ThemedSwitchRow(
                    title = stringResource(R.string.world_build_studio_fullbright),
                    checked = face.fullbright,
                    onCheckedChange = { fb ->
                        val _ = state.updateFaceAppearance(prim.localId) { it.copy(fullbright = fb) }
                    },
                    modifier = Modifier.testTag("offline_build_fullbright"),
                )
            }
        }

        // Repeat U/V, Offset U/V, Rotation
        ThemedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ThemedTextField(
                        value = repeatUText,
                        onValueChange = { repeatUText = it },
                        label = { Text(stringResource(R.string.world_build_studio_repeat_u)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .weight(1f)
                            .preserveBuildStudioFocus()
                            .testTag("offline_build_repeat_u"),
                    )
                    ThemedTextField(
                        value = repeatVText,
                        onValueChange = { repeatVText = it },
                        label = { Text(stringResource(R.string.world_build_studio_repeat_v)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .weight(1f)
                            .preserveBuildStudioFocus()
                            .testTag("offline_build_repeat_v"),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ThemedTextField(
                        value = offsetUText,
                        onValueChange = { offsetUText = it },
                        label = { Text(stringResource(R.string.world_build_studio_offset_u)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .weight(1f)
                            .preserveBuildStudioFocus()
                            .testTag("offline_build_offset_u"),
                    )
                    ThemedTextField(
                        value = offsetVText,
                        onValueChange = { offsetVText = it },
                        label = { Text(stringResource(R.string.world_build_studio_offset_v)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .weight(1f)
                            .preserveBuildStudioFocus()
                            .testTag("offline_build_offset_v"),
                    )
                }
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_build_studio_rotation),
                    value = rotDeg,
                    valueRange = -180f..180f,
                    unit = SliderValueUnit.DEGREES,
                    onValueChange = { deg ->
                        val rad = BuildStudioTextureLogic.degreesToRadians(deg)
                        val _ = state.updateFaceAppearance(prim.localId) { it.copy(rotation = rad) }
                    },
                    testTagPrefix = "offline_build_tex_rotation",
                )
                ThemedButton(
                    onClick = {
                        val ru = LocaleFormatters.parseDecimalFloat(repeatUText) ?: face.repeatU
                        val rv = LocaleFormatters.parseDecimalFloat(repeatVText) ?: face.repeatV
                        val ou = (LocaleFormatters.parseDecimalFloat(offsetUText) ?: face.offsetU).coerceIn(-1f, 1f)
                        val ov = (LocaleFormatters.parseDecimalFloat(offsetVText) ?: face.offsetV).coerceIn(-1f, 1f)
                        val _ = state.updateFaceAppearance(prim.localId) {
                            it.copy(repeatU = ru, repeatV = rv, offsetU = ou, offsetV = ov)
                        }
                    },
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_texture_apply"),
                ) {
                    Text(stringResource(R.string.world_build_studio_apply_texture_color))
                }
            }
        }

        // Mapping, Shininess, Bumpiness (reusing BuildStudioTextureLogic enums)
        ThemedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ThemedSectionTitle(stringResource(R.string.world_build_studio_mapping))
                val activeMapping = LegacyMappingOption.fromWireValue(face.texGen) ?: LegacyMappingOption.DEFAULT
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LegacyMappingOption.entries.forEach { option ->
                        ThemedChip(
                            selected = activeMapping == option,
                            onClick = {
                                val _ = state.updateFaceAppearance(prim.localId) {
                                    it.copy(texGen = option.wireValue)
                                }
                            },
                            label = { Text(stringResource(option.labelRes)) },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_build_mapping_${option.testTagSuffix}"),
                        )
                    }
                }

                BuildStudioPlanarAlignButton(
                    backend = backend,
                    liveObject = prim,
                    effectiveSelectedIds = state.selectedLocalIds.toList(),
                    faceIdx = state.selectedFaceIndex,
                    texGen = face.texGen,
                    extendedFields = offlineExtendedFields,
                    onRecordTextureEdit = { _, _ -> },
                    onApplyAlignedFace = { updatedFace ->
                        repeatUText = LocaleFormatters.formatTrimmedDecimal(updatedFace.repeatU.toDouble(), 3)
                        repeatVText = LocaleFormatters.formatTrimmedDecimal(updatedFace.repeatV.toDouble(), 3)
                        offsetUText = LocaleFormatters.formatTrimmedDecimal(updatedFace.offsetU.toDouble(), 3)
                        offsetVText = LocaleFormatters.formatTrimmedDecimal(updatedFace.offsetV.toDouble(), 3)
                    },
                    onStatus = onStatus,
                )

                ThemedSectionTitle(stringResource(R.string.world_build_studio_shininess))
                val activeShininess = LegacyShininessOption.fromWireValue(face.shininess)
                ThemedFlowActionRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    horizontalSpacing = 6.dp,
                ) {
                    LegacyShininessOption.entries.forEach { option ->
                        ThemedChip(
                            selected = activeShininess == option,
                            onClick = {
                                val _ = state.updateFaceAppearance(prim.localId) {
                                    it.copy(shininess = option.wireValue)
                                }
                            },
                            label = { Text(stringResource(option.labelRes)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_build_shininess_${option.testTagSuffix}"),
                        )
                    }
                }

                ThemedSectionTitle(stringResource(R.string.world_build_studio_bumpiness))
                val activeBump = LegacyBumpinessOption.fromWireValue(face.bumpiness)
                val bumpLabel = activeBump?.let { stringResource(it.labelRes) }
                    ?: stringResource(R.string.world_build_studio_bumpiness_custom, face.bumpiness)
                Box(modifier = Modifier.fillMaxWidth()) {
                    ThemedButton(
                        onClick = { bumpMenuExpanded = true },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("offline_build_bumpiness_selector"),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = bumpLabel,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                imageVector = Icons.Filled.ArrowDropDown,
                                contentDescription = null,
                            )
                        }
                    }
                    ThemedDropdownMenu(
                        expanded = bumpMenuExpanded,
                        onDismissRequest = { bumpMenuExpanded = false },
                    ) {
                        LegacyBumpinessOption.entries.forEach { option ->
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(option.labelRes)) },
                                onClick = {
                                    val _ = state.updateFaceAppearance(prim.localId) {
                                        it.copy(bumpiness = option.wireValue)
                                    }
                                    bumpMenuExpanded = false
                                },
                                modifier = Modifier.testTag("offline_build_bumpiness_${option.testTagSuffix}"),
                            )
                        }
                    }
                }
            }
        }
    }
}
