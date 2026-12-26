package app.linkpoint.viewer.ui

import android.content.Context
import android.content.res.Resources
import android.net.Uri
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.image.LocalTextureStore
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.scene.BuildCoordinateFrame
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.LocalScenePrimMapper
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.ParcelBudgetPreset
import app.linkpoint.core.scene.PrimToColladaExporter
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.viewer.BuildShapeClipboard
import app.linkpoint.viewer.LocalGridRuntime
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.OfflineBuildStudioController
import app.linkpoint.viewer.OfflineBuildStudioPersistenceState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ViewerHostLocalTextureController
import app.linkpoint.viewer.data.OfflineOutboxResult
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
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
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLinearProgressIndicator
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedUndoRedoHeaderActions
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.world.ArSpatialInspectorSubject
import app.linkpoint.viewer.world.ArSpatialSubjectAdapter
import app.linkpoint.viewer.world.BuildStudioAsyncAssetResolver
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
import app.linkpoint.viewer.world.shared.MeasurePinId
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import app.linkpoint.viewer.world.shared.ViewportGizmoKind
import app.linkpoint.viewer.world.shared.ViewportGizmoProjector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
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

private enum class PendingPfsOverwriteAction {
    OPEN,
    RECOVER,
}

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
    val details = summary.warnings.filter { it.isNotBlank() }
    return if (details.isEmpty()) {
        baseMessage + warningSuffix
    } else {
        baseMessage + warningSuffix + "\n" + details.joinToString("\n")
    }
}

internal fun queryColladaExportAllocatableSpaceBytes(
    context: Context,
    dir: File,
): Long {
    var target: File? = dir
    while (target != null && !target.exists()) target = target.parentFile
    val resolved = target ?: context.cacheDir
    val androidReported = runCatching {
        val sm = context.getSystemService(StorageManager::class.java)
        if (sm != null) {
            sm.getAllocatableBytes(sm.getUuidForPath(resolved))
        } else {
            StatFs(resolved.absolutePath).availableBytes
        }
    }.getOrElse {
        runCatching { StatFs(resolved.absolutePath).availableBytes }.getOrDefault(0L)
    }
    return if (androidReported > 0L) androidReported else resolved.usableSpace.coerceAtLeast(0L)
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

    is InsufficientColladaStorageException -> resources.getString(
        R.string.offline_build_collada_insufficient_storage_error,
        AssetCacheManager.formatBytes(error.requiredBytes),
        AssetCacheManager.formatBytes(error.availableBytes),
    )

    is FileNotFoundException -> resources.getString(
        R.string.offline_build_collada_export_failed,
        resources.getString(R.string.shell_saf_open_destination_failed),
    )

    else -> resources.getString(
        R.string.offline_build_collada_export_failed,
        resources.getString(R.string.shell_dest_unknown_error),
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
    accountScope: String? = null,
    outboxStore: OfflineOutboxStore? = host?.offlineOutboxStore,
    preFlightEvaluator: ((Context, RenderEngineBackend, FilamentGraphicsApi) -> BuildStudioPreFlightDecision)? = null,
    rendererFactory: ((Context, BuildStudioPreFlightDecision) -> BuildStudioViewportRenderer)? = null,
    localAssetStore: StudioLocalAssetStore? = null,
    offlineBaseMaterialLookup: (suspend (UUID) -> GltfMaterial?)? = null,
    colladaAvailableSpaceBytesProvider: ((File) -> Long)? = null,
    outboxStagingFreeSpaceBytesProvider: ((File) -> Long)? = null,
    outboxTierDefaults: DeviceTierDefaults? = null,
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
    var fallbackRetainedPbrMaterials by remember { mutableStateOf<Map<UUID, GltfMaterial>>(emptyMap()) }
    var fallbackRetainedNonTextureAssets by remember { mutableStateOf<Map<UUID, PfsBundledAsset>>(emptyMap()) }
    var fallbackRetainedAssetsVersion by remember { mutableIntStateOf(0) }
    val controllerRetainedAssetsVersion by if (controller != null) {
        controller.retainedAssetsVersion.collectAsStateWithLifecycle()
    } else {
        remember { mutableIntStateOf(0) }
    }
    val retainedAssetsVersion = controllerRetainedAssetsVersion + fallbackRetainedAssetsVersion
    val currentFallbackPbrMaterials by rememberUpdatedState(fallbackRetainedPbrMaterials)
    val currentFallbackNonTextureAssets by rememberUpdatedState(fallbackRetainedNonTextureAssets)
    val currentDeviceTier by rememberUpdatedState(deviceTier)

    val projectBaseMaterialProvider: (UUID) -> GltfMaterial? = remember(controller) {
        { matId: UUID ->
            controller?.retainedPbrMaterial(matId) ?: currentFallbackPbrMaterials[matId]
        }
    }
    val projectMeshBytesProvider: (UUID) -> ByteArray? = remember(controller) {
        { assetId: UUID ->
            val asset = controller?.retainedNonTextureAsset(assetId)
                ?: currentFallbackNonTextureAssets[assetId]
            asset?.takeIf { it.kind == PfsAssetKind.MESH }?.bytes
        }
    }
    val projectSculptBytesProvider: (UUID) -> ByteArray? = remember(controller) {
        { assetId: UUID ->
            val asset = controller?.retainedNonTextureAsset(assetId)
                ?: currentFallbackNonTextureAssets[assetId]
            asset?.takeIf { it.kind == PfsAssetKind.SCULPT }?.bytes
        }
    }
    val studioAssetResolver = remember(
        controller,
        host,
        gridKey,
        projectBaseMaterialProvider,
        projectMeshBytesProvider,
        projectSculptBytesProvider,
    ) {
        val effectiveGrid = GridCacheKey.sanitize(gridKey)
        BuildStudioAsyncAssetResolver(
            projectBaseMaterialProvider = projectBaseMaterialProvider,
            projectMeshBytesProvider = projectMeshBytesProvider,
            projectSculptBytesProvider = projectSculptBytesProvider,
            assetCacheManager = host?.caches,
            effectiveGridKeyProvider = { effectiveGrid },
            deviceTierProvider = { currentDeviceTier },
        )
    }

    val exportMeshBytesProvider: (UUID) -> ByteArray? = remember(
        host,
        gridKey,
        projectMeshBytesProvider,
    ) {
        val cache = host?.caches
        val effectiveGrid = GridCacheKey.sanitize(gridKey)
        val provider: (UUID) -> ByteArray? = { assetId: UUID ->
            projectMeshBytesProvider(assetId)
                ?: cache?.readCachedBytesForGrid(effectiveGrid, CacheBucket.MESHES_ASSETS, "mesh_$assetId")
        }
        provider
    }
    val exportSculptBytesProvider: (UUID) -> ByteArray? = remember(
        host,
        gridKey,
        projectSculptBytesProvider,
    ) {
        val cache = host?.caches
        val effectiveGrid = GridCacheKey.sanitize(gridKey)
        val provider: (UUID) -> ByteArray? = { assetId: UUID ->
            projectSculptBytesProvider(assetId)
                ?: cache?.readCachedBytesForGrid(effectiveGrid, CacheBucket.TEXTURES, "tex_$assetId")
        }
        provider
    }
    val exportBaseMaterialProvider: (UUID) -> GltfMaterial? = remember(
        host,
        gridKey,
        studioAssetResolver,
    ) {
        val cache = host?.caches
        val effectiveGrid = GridCacheKey.sanitize(gridKey)
        val provider: (UUID) -> GltfMaterial? = { matId: UUID ->
            studioAssetResolver.peekBaseMaterial(matId)
                ?: cache?.readCachedBytesForGrid(effectiveGrid, CacheBucket.GLTF_ASSETS, "mat_$matId")
                    ?.let { runCatching { GltfMaterial.parseAsset(it) }.getOrNull() }
        }
        provider
    }

    val resolvedOfflineBaseMaterialLookup: (suspend (UUID) -> GltfMaterial?)? =
        offlineBaseMaterialLookup ?: remember(controller, host, gridKey, projectBaseMaterialProvider) {
            val cache = host?.caches
            val effectiveGrid = GridCacheKey.sanitize(gridKey)
            val lookup: suspend (UUID) -> GltfMaterial? = { matId: UUID ->
                projectBaseMaterialProvider(matId)
                    ?: cache?.let { caches ->
                        withContext(Dispatchers.IO) {
                            caches.readCachedBytesForGrid(effectiveGrid, CacheBucket.GLTF_ASSETS, "mat_$matId")
                                ?.let { runCatching { GltfMaterial.parseAsset(it) }.getOrNull() }
                        }
                    }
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

    val studioSession = remember(state, studioAssetResolver) {
        OfflineBuildStudioSession(
            scene = state.scene,
            localMeshResolver = studioAssetResolver::peekMesh,
            localSculptResolver = studioAssetResolver::peekSculpt,
        )
    }

    LaunchedEffect(host, studioAssetResolver, studioSession) {
        host?.assetCacheClearGeneration?.drop(1)?.collect {
            studioAssetResolver.clearAll()
            studioSession.clearCaches()
        }
    }

    val backend = remember(state) { OfflineSceneBuildBackend(state) }
    var activeTab by rememberSaveable { mutableStateOf(BuildStudioTab.OBJECT) }
    var createPreset by rememberSaveable { mutableStateOf(OfflinePrimShapePreset.BOX) }
    var showWeightBreakdown by rememberSaveable { mutableStateOf(false) }
    var showBudgetControls by rememberSaveable { mutableStateOf(false) }
    var customBudgetInput by rememberSaveable { mutableStateOf("") }
    var showLinearArray by rememberSaveable { mutableStateOf(false) }
    var showColladaExportDialog by rememberSaveable { mutableStateOf(false) }
    var arInspectorSubject by remember { mutableStateOf<ArSpatialInspectorSubject?>(null) }
    var isExportingCollada by remember { mutableStateOf(false) }
    var stagedExportPath by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingExportFormat by rememberSaveable { mutableStateOf(OfflineColladaExportFormat.SINGLE_DAE) }
    var stagedExportPrimCount by rememberSaveable { mutableIntStateOf(0) }
    var stagedExportGeometryCount by rememberSaveable { mutableIntStateOf(0) }
    var stagedExportTriangleCount by rememberSaveable { mutableIntStateOf(0) }
    var stagedExportFileCount by rememberSaveable { mutableIntStateOf(0) }
    var stagedExportWarningsText by rememberSaveable { mutableStateOf("") }
    var statusBanner by remember { mutableStateOf<BuildStudioStatus?>(null) }
    var copiedFace by remember { mutableStateOf<CopiedFaceParameters?>(null) }
    var faceDropperActive by rememberSaveable { mutableStateOf(false) }
    var copiedShape by remember { mutableStateOf(BuildShapeClipboard()) }
    var pfsWorking by remember { mutableStateOf(false) }
    var pendingPfsOverwriteAction by rememberSaveable { mutableStateOf<PendingPfsOverwriteAction?>(null) }
    var showOutboxQueueDialog by rememberSaveable { mutableStateOf(false) }
    var isQueueingToOutbox by remember { mutableStateOf(false) }
    val normalizedAccountScope = accountScope?.trim()?.takeIf { it.isNotEmpty() }
    val hasSelectedAccount = normalizedAccountScope != null && outboxStore != null
    val isProjectBusy = pfsWorking || persistenceState.isWorking || isQueueingToOutbox

    val openPfsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        pfsWorking = true
        statusBanner = null
        val _ = scope.launch {
            try {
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
                                val _ = LocalScenePrimMapper.restoreBundledLocalTextures(
                                    project = parsed.project,
                                    assetStore = effectiveLocalAssetStore,
                                )
                                val restored = LocalScenePrimMapper.restoreSceneSnapshot(parsed.project.prims)
                                withContext(Dispatchers.Main.immediate) {
                                    fallbackRetainedPbrMaterials = parsed.project.pbrMaterials.toMap()
                                    fallbackRetainedNonTextureAssets = parsed.project.assets.filterValues {
                                        it.kind != PfsAssetKind.TEXTURE
                                    }
                                    fallbackRetainedAssetsVersion++
                                    state.replaceSceneObjects(
                                        prims = restored.objects,
                                        clearHistory = true,
                                        notifyMutation = false,
                                        inspectInfoByLocalId = restored.inspectInfoByLocalId,
                                        taskInventoryByLocalId = restored.taskInventoryByLocalId,
                                        faceMaterialOverridesByLocalId = restored.faceMaterialOverridesByLocalId,
                                        faceLegacyMaterialsByLocalId = restored.faceLegacyMaterialsByLocalId,
                                    )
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
                                err.toUserFacingError(ctx),
                            ),
                            isError = true,
                        )
                    },
                )
            } finally {
                pfsWorking = false
            }
        }
    }

    val savePfsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        pfsWorking = true
        statusBanner = null
        val _ = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    SafDocumentWriter.writeStream(
                        context = ctx,
                        uri = uri,
                        openErrorMessage = ctx.getString(R.string.shell_dest_oar_open_failed),
                    ) { output ->
                        if (controller != null) {
                            controller.exportPfs(output)
                        } else {
                            val prims = state.buildLocalScenePrims()
                            val assets = LocalScenePrimMapper.collectReferencedLocalTextureAssets(
                                prims = prims,
                                textureStore = effectiveTextureStore,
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
                                err.toUserFacingError(ctx),
                            ),
                            isError = true,
                        )
                    },
                )
            } finally {
                pfsWorking = false
            }
        }
    }

    val launchOpenPfsPicker: () -> Unit = {
        val _ = openPfsLauncher.safeLaunch(
            arrayOf("application/zip", "application/octet-stream", "*/*"),
        ) {
            statusBanner = BuildStudioStatus(
                message = ctx.getString(R.string.picker_file_unavailable),
                isError = true,
            )
        }
    }

    val launchRecoverPfs: () -> Unit = launchRecover@{
        val activeController = controller ?: return@launchRecover
        pfsWorking = true
        statusBanner = null
        val _ = scope.launch {
            try {
                val result = try {
                    Result.success(activeController.recoverFromStore())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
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
                                err.toUserFacingError(ctx),
                            ),
                            isError = true,
                        )
                    },
                )
            } finally {
                pfsWorking = false
            }
        }
    }

    var gizmoMode by rememberSaveable { mutableStateOf(GizmoMode.TRANSLATE) }
    var measurePointA by remember(state) { mutableStateOf<Vec3?>(null) }
    var measurePointB by remember(state) { mutableStateOf<Vec3?>(null) }
    var measureShowAvatarSilhouette by rememberSaveable { mutableStateOf(false) }
    var measureAvatarHeightMeters by rememberSaveable {
        mutableFloatStateOf(ViewportGizmoProjector.DEFAULT_AVATAR_HEIGHT_METERS)
    }
    fun pinMeasurePoint(point: Vec3) {
        when {
            measurePointA == null -> measurePointA = point

            measurePointB == null -> measurePointB = point

            else -> {
                measurePointA = point
                measurePointB = null
            }
        }
    }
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
    val propsMap: Map<UUID, ObjectInspectInfo> = remember(prims, state.revision) {
        buildMap(prims.size) {
            for (prim in prims) {
                val uuid = prim.fullId ?: continue
                val info = state.inspectInfoFor(prim.localId) ?: continue
                put(uuid, info)
            }
        }
    }
    val advisoryEstimate = state.advisoryLandImpactEstimate()
    val budgetEvaluation = state.parcelBudgetEvaluation()
    val selectedPrim = state.primarySelectedPrim()
    val selectedInspectInfo = selectedPrim?.let { state.inspectInfoFor(it.localId) }
    val posSizeDecimals = state.gridSettings.decimalPrecision
    val rotDecimals = if (state.gridSettings.decimalPrecision == BuildGridSettings.DEFAULT_DECIMAL_PRECISION) {
        1
    } else {
        state.gridSettings.decimalPrecision
    }
    val promotedRoots = state.promotedSelectedRoots()
    val anchorRootId = resolveAlignAnchorRootId(promotedRoots, state.primarySelectedId)
    val undoRedoUi = resolveOfflineBuildUndoRedoUiState(
        resources = resources,
        nextUndoEntry = state.nextUndoEntry,
        nextRedoEntry = state.nextRedoEntry,
    )

    val isGizmoLocked = state.isSelectionLockedForGizmo()
    val gizmoConfig = remember(
        state.selectedLocalIds,
        state.gridSettings,
        state.editLinkedEnabled,
        state.multiSelectEnabled,
        isGizmoLocked,
        gizmoMode,
        uiDensity,
        measurePointA,
        measurePointB,
        measureShowAvatarSilhouette,
        measureAvatarHeightMeters,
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
            isObjectLocked = isGizmoLocked,
            buildEditLinkedMode = state.editLinkedEnabled,
            buildMultiSelectMode = state.multiSelectEnabled,
            selectedLocalIds = state.selectedLocalIds,
            density = uiDensity,
            measurePointA = measurePointA,
            measurePointB = measurePointB,
            measureShowAvatarSilhouette = measureShowAvatarSilhouette,
            measureAvatarHeightMeters = measureAvatarHeightMeters,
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
            onBuildTransformCancel = {
                state.onGizmoTransformCancelled()
            },
            onMeasurePinDrag = { pin, worldPoint, _ ->
                when (pin) {
                    MeasurePinId.POINT_A -> measurePointA = worldPoint
                    MeasurePinId.POINT_B -> measurePointB = worldPoint
                }
            },
        )
    }

    LaunchedEffect(stagedExportPath, host) {
        val staged = OfflineColladaExportHelper.resolveStagedFile(ctx.cacheDir, stagedExportPath)
        if (staged != null) {
            OfflineColladaExportHelper.registerActiveStagedFile(staged)
            host?.activeColladaStagedExportPath = staged.absolutePath
        }
    }

    fun releaseActiveStagedExportProtection(path: String?) {
        if (path.isNullOrBlank()) return
        OfflineColladaExportHelper.unregisterActiveStagedFile(path)
        if (host?.activeColladaStagedExportPath == path) {
            host.activeColladaStagedExportPath = null
        }
    }

    fun clearStagedExport(deleteFile: Boolean) {
        val pathToDelete = stagedExportPath
        stagedExportPath = null
        stagedExportPrimCount = 0
        stagedExportGeometryCount = 0
        stagedExportTriangleCount = 0
        stagedExportFileCount = 0
        stagedExportWarningsText = ""
        if (deleteFile && !pathToDelete.isNullOrBlank()) {
            releaseActiveStagedExportProtection(pathToDelete)
            val _ = scope.launch(Dispatchers.IO) {
                OfflineColladaExportHelper.discardStagedFile(ctx.cacheDir, pathToDelete)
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
            warnings = stagedExportWarningsText
                .split('\n')
                .filter { it.isNotBlank() },
        )
        clearStagedExport(deleteFile = false)
        isExportingCollada = true
        statusBanner = null
        val _ = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val stagedFile = OfflineColladaExportHelper.resolveStagedFile(ctx.cacheDir, path)
                    if (stagedFile == null || !stagedFile.isFile || !stagedFile.canRead()) {
                        try {
                            val _ = DocumentsContract.deleteDocument(ctx.contentResolver, uri)
                        } catch (_: Exception) {
                            // Best-effort cleanup of empty SAF document when staged cache file is gone.
                        }
                        releaseActiveStagedExportProtection(path)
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
                            OfflineColladaExportHelper.discardStagedFile(ctx.cacheDir, path)
                            releaseActiveStagedExportProtection(path)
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
                // Also retire the stage if cancellation occurred before the IO block started.
                withContext(NonCancellable + Dispatchers.IO) {
                    OfflineColladaExportHelper.discardStagedFile(ctx.cacheDir, path)
                    releaseActiveStagedExportProtection(path)
                }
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

    val openQueueOutboxDialog: () -> Unit = {
        when {
            !hasSelectedAccount -> {
                statusBanner = BuildStudioStatus(
                    message = ctx.getString(R.string.offline_build_outbox_no_account_notice),
                    isError = true,
                )
            }

            prims.isEmpty() -> {
                statusBanner = BuildStudioStatus(
                    message = ctx.getString(R.string.offline_build_outbox_error_empty_scene),
                    isError = true,
                )
            }

            else -> {
                statusBanner = null
                showOutboxQueueDialog = true
            }
        }
    }

    if (showOutboxQueueDialog) {
        OfflineStudioOutboxQueueDialog(
            initialProjectName = controller?.currentProjectName()
                ?: OfflineBuildStudioController.DEFAULT_PROJECT_NAME,
            primCount = prims.size,
            isQueueing = isQueueingToOutbox,
            onDismiss = { showOutboxQueueDialog = false },
            onConfirm = { request ->
                val scopeKey = normalizedAccountScope
                val store = outboxStore
                if (scopeKey == null || store == null) {
                    showOutboxQueueDialog = false
                    statusBanner = BuildStudioStatus(
                        message = ctx.getString(R.string.offline_build_outbox_no_account_notice),
                        isError = true,
                    )
                } else {
                    showOutboxQueueDialog = false
                    isQueueingToOutbox = true
                    statusBanner = null
                    val _ = scope.launch {
                        var stagedFile: File? = null
                        try {
                            val project = withContext(Dispatchers.IO) {
                                if (controller != null) {
                                    controller.snapshotProject(request.projectName)
                                } else {
                                    val snapshotPrims = state.buildLocalScenePrims()
                                    val pbrMaterials = LinkedHashMap<UUID, GltfMaterial>(currentFallbackPbrMaterials)
                                    val materialLookup = resolvedOfflineBaseMaterialLookup
                                    if (materialLookup != null) {
                                        for (prim in snapshotPrims) {
                                            for (matId in prim.materialIds) {
                                                if (matId != app.linkpoint.core.llsd.Llsd.NIL_UUID && matId !in pbrMaterials) {
                                                    materialLookup(matId)?.let { pbrMaterials[matId] = it }
                                                }
                                            }
                                        }
                                    }
                                    val textureAssets = LocalScenePrimMapper.collectReferencedLocalTextureAssets(
                                        prims = snapshotPrims,
                                        textureStore = effectiveTextureStore,
                                        pbrMaterials = pbrMaterials,
                                    )
                                    val mergedAssets = LinkedHashMap<UUID, PfsBundledAsset>(
                                        currentFallbackNonTextureAssets.size + textureAssets.size,
                                    )
                                    mergedAssets.putAll(currentFallbackNonTextureAssets)
                                    mergedAssets.putAll(textureAssets)
                                    PrimforgeProject(
                                        manifest = PfsManifest(projectName = request.projectName),
                                        regionName = request.projectName,
                                        prims = snapshotPrims,
                                        pbrMaterials = pbrMaterials,
                                        assets = mergedAssets,
                                    )
                                }
                            }
                            if (project.prims.isEmpty()) {
                                statusBanner = BuildStudioStatus(
                                    message = ctx.getString(R.string.offline_build_outbox_error_empty_scene),
                                    isError = true,
                                )
                                return@launch
                            }
                            val resolvedOutboxTierDefaults = outboxTierDefaults
                                ?: host?.prefs?.deviceTierDefaults
                                ?: tierDefaults
                            val freeSpaceProvider: (File) -> Long = outboxStagingFreeSpaceBytesProvider
                                ?: { dir -> allocatableSpaceBytesForStaging(ctx, dir) }
                            val targetFile = withContext(Dispatchers.IO) {
                                stageOfflineOutboxBuild(
                                    filesDir = ctx.filesDir,
                                    accountScope = scopeKey,
                                    project = project,
                                    outboxStore = store,
                                    maxTotalBytes = resolvedOutboxTierDefaults.offlineOutboxStagedBuildsMaxBytes,
                                    minFreeSpaceBytes = resolvedOutboxTierDefaults.offlineOutboxBuildsMinFreeDiskBytes,
                                    freeSpaceProvider = freeSpaceProvider,
                                )
                            }
                            stagedFile = targetFile
                            val enqueueResult = withContext(Dispatchers.IO) {
                                store.enqueueStudioBuildSync(
                                    accountScope = scopeKey,
                                    projectId = project.manifest.projectId,
                                    projectName = request.projectName,
                                    pfsFilePath = targetFile.absolutePath,
                                    targetRegionName = request.targetRegionName,
                                    targetRegionHandle = null,
                                    targetParcelName = null,
                                    uploadBundledAssets = request.uploadBundledAssets,
                                    approvedUploadFeeLinden = null,
                                    conflictResolution = request.conflictResolution,
                                )
                            }
                            when (enqueueResult) {
                                is OfflineOutboxResult.Ok -> {
                                    if (
                                        host != null &&
                                        store === host.offlineOutboxStore &&
                                        OfflineOutboxStore.sanitizeScope(host.activeAccountKey()) ==
                                        OfflineOutboxStore.sanitizeScope(scopeKey)
                                    ) {
                                        val refreshed = withContext(Dispatchers.IO) {
                                            store.loadItems(scopeKey)
                                        }
                                        host.pendingOutboxItems.value = refreshed
                                    }
                                    statusBanner = BuildStudioStatus(
                                        message = ctx.getString(
                                            R.string.world_build_rez_studio_plan_queued_offline_status,
                                            request.projectName,
                                        ),
                                        isError = false,
                                    )
                                }

                                is OfflineOutboxResult.Error -> {
                                    withContext(Dispatchers.IO) {
                                        val _ = runCatching { targetFile.delete() }
                                    }
                                    statusBanner = BuildStudioStatus(
                                        message = formatOfflineOutboxError(
                                            context = ctx,
                                            code = enqueueResult.code,
                                            detail = enqueueResult.detail,
                                        ),
                                        isError = true,
                                    )
                                }
                            }
                        } catch (ce: CancellationException) {
                            stagedFile?.let { file ->
                                val _ = runCatching { file.delete() }
                            }
                            throw ce
                        } catch (stagingFailure: OfflineOutboxBuildStagingException) {
                            stagedFile?.let { file ->
                                withContext(Dispatchers.IO) {
                                    val _ = runCatching { file.delete() }
                                }
                            }
                            val errMsg = when (stagingFailure.reason) {
                                OfflineOutboxBuildStagingFailureReason.INSUFFICIENT_FREE_SPACE ->
                                    resources.getString(R.string.world_build_rez_studio_plan_queue_insufficient_space)

                                OfflineOutboxBuildStagingFailureReason.QUOTA_EXCEEDED ->
                                    resources.getString(R.string.world_build_rez_studio_plan_queue_quota_exceeded)

                                OfflineOutboxBuildStagingFailureReason.IO_ERROR ->
                                    resources.getString(R.string.world_build_rez_studio_plan_queue_stage_failed)
                            }
                            statusBanner = BuildStudioStatus(
                                message = errMsg,
                                isError = true,
                            )
                        } catch (e: Exception) {
                            stagedFile?.let { file ->
                                withContext(Dispatchers.IO) {
                                    val _ = runCatching { file.delete() }
                                }
                            }
                            statusBanner = BuildStudioStatus(
                                message = ctx.getString(
                                    R.string.shell_dest_pfs_failed,
                                    e.toUserFacingError(ctx),
                                ),
                                isError = true,
                            )
                        } finally {
                            isQueueingToOutbox = false
                        }
                    }
                }
            },
        )
    }

    if (showLinearArray) {
        OfflineLinearArrayDialog(state, onDismiss = { showLinearArray = false })
    }

    val activeOverwriteAction = pendingPfsOverwriteAction
    if (activeOverwriteAction != null) {
        val isRecover = activeOverwriteAction == PendingPfsOverwriteAction.RECOVER
        ThemedDialog(
            title = stringResource(
                if (isRecover) {
                    R.string.offline_grid_pfs_overwrite_recover_title
                } else {
                    R.string.offline_grid_pfs_overwrite_open_title
                },
            ),
            onDismissRequest = { pendingPfsOverwriteAction = null },
            dismissButton = {
                ThemedButton(
                    onClick = { pendingPfsOverwriteAction = null },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_pfs_overwrite_cancel"),
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        pendingPfsOverwriteAction = null
                        if (isRecover) {
                            launchRecoverPfs()
                        } else {
                            launchOpenPfsPicker()
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_pfs_overwrite_confirm"),
                ) {
                    Text(
                        stringResource(
                            if (isRecover) {
                                R.string.offline_grid_pfs_overwrite_confirm_recover
                            } else {
                                R.string.offline_grid_pfs_overwrite_confirm_open
                            },
                        ),
                    )
                }
            },
        ) {
            Text(
                text = stringResource(
                    if (isRecover) {
                        R.string.offline_grid_pfs_overwrite_recover_message
                    } else {
                        R.string.offline_grid_pfs_overwrite_open_message
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("offline_build_pfs_overwrite_dialog"),
            )
        }
    }

    if (showColladaExportDialog) {
        OfflineColladaExportDialog(
            allPrims = prims,
            selectedLocalIds = state.selectedLocalIds,
            isExporting = isExportingCollada,
            meshBytesProvider = exportMeshBytesProvider,
            sculptBytesProvider = exportSculptBytesProvider,
            decodedMeshProvider = studioAssetResolver::peekMesh,
            decodedSculptProvider = studioAssetResolver::peekSculpt,
            baseMaterialProvider = exportBaseMaterialProvider,
            materialOverridesProvider = state.scene::overridesFor,
            localTextureExists = effectiveLocalAssetStore::hasPng,
            onDismiss = { showColladaExportDialog = false },
            onConfirmExport = { targetPrims, format, policy ->
                showColladaExportDialog = false
                clearStagedExport(deleteFile = true)
                isExportingCollada = true
                statusBanner = null
                val _ = scope.launch {
                    val spaceProvider: (File) -> Long = colladaAvailableSpaceBytesProvider
                        ?: { dir -> queryColladaExportAllocatableSpaceBytes(ctx, dir) }
                    var producedStage: OfflineStagedColladaExport? = null
                    val stagedResult = try {
                        val staged = withContext(Dispatchers.IO) {
                            OfflineColladaExportHelper.stageExportToCacheFile(
                                prims = targetPrims,
                                format = format,
                                cacheDir = ctx.cacheDir,
                                faceLimitPolicy = policy,
                                localTextureExists = effectiveLocalAssetStore::hasPng,
                                localTexturePngStreamer = effectiveLocalAssetStore::streamPngTo,
                                availableSpaceBytesProvider = spaceProvider,
                                meshBytesProvider = exportMeshBytesProvider,
                                sculptBytesProvider = exportSculptBytesProvider,
                                decodedMeshProvider = studioAssetResolver::peekMesh,
                                decodedSculptProvider = studioAssetResolver::peekSculpt,
                                baseMaterialProvider = exportBaseMaterialProvider,
                                materialOverridesProvider = state.scene::overridesFor,
                            ).also { producedStage = it }
                        }
                        host?.activeColladaStagedExportPath = staged.file.absolutePath
                        Result.success(staged)
                    } catch (ce: CancellationException) {
                        withContext(NonCancellable + Dispatchers.IO) {
                            OfflineColladaExportHelper.discardStagedFile(ctx.cacheDir, producedStage?.file?.absolutePath)
                        }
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
                            stagedExportWarningsText = staged.summary.warnings
                                .filter { it.isNotBlank() }
                                .joinToString("\n")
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
            hasRequestedCameraPermission = host?.let { viewerHost -> { viewerHost.hasRequestedCameraPermission() } },
            markCameraPermissionRequested = host?.let { viewerHost -> { viewerHost.markCameraPermissionRequested() } },
        )
    }

    val viewportContentDescription = stringResource(R.string.offline_build_studio_viewport_cd)
    val inspectorScrollState = rememberScrollState()

    val viewportPane: @Composable (Modifier, Boolean) -> Unit = { paneModifier, fillViewportHeight ->
        Column(
            modifier = paneModifier,
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            val viewportModifier = if (fillViewportHeight) {
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
            } else if (force2DFallback) {
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 96.dp, max = 160.dp)
            } else {
                Modifier
                    .fillMaxWidth()
                    .height(188.dp)
            }
            Box(modifier = viewportModifier) {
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
                        if (faceDropperActive) {
                            if (hit != null) {
                                val liveObj = state.scene.get(hit.obj.localId) ?: hit.obj
                                val sampleFaceIdx = hit.faceIndex.coerceAtLeast(0)
                                val objName = state.inspectInfoFor(liveObj.localId)?.name?.takeIf { it.isNotBlank() }
                                val label = if (objName != null) {
                                    ctx.getString(R.string.world_build_studio_swatch_object_face_label, objName, sampleFaceIdx)
                                } else {
                                    ctx.getString(R.string.world_build_studio_swatch_default_face_label, sampleFaceIdx)
                                }
                                val sampled = BuildStudioMaterialSwatchLogic.sampleFaceToSwatch(
                                    obj = liveObj,
                                    faceIndex = sampleFaceIdx,
                                    scene = state.scene,
                                    label = label,
                                    sourceObjectName = objName,
                                    baseMaterialLookup = projectBaseMaterialProvider,
                                )
                                val addResult = BuildStudioMaterialSwatchSession.add(sampled)
                                faceDropperActive = false
                                statusBanner = when (addResult) {
                                    is SwatchAddResult.Added -> BuildStudioStatus(
                                        message = ctx.getString(
                                            R.string.world_build_studio_swatch_sampled_status,
                                            addResult.added.label,
                                        ),
                                        isError = false,
                                    )

                                    is SwatchAddResult.TrayFullAllPinned -> BuildStudioStatus(
                                        message = ctx.getString(R.string.world_build_studio_swatch_tray_full_pinned),
                                        isError = true,
                                    )
                                }
                            }
                        } else if (gizmoMode == GizmoMode.MEASURE) {
                            if (hit != null) {
                                pinMeasurePoint(hit.worldPoint)
                            }
                        } else if (hit == null) {
                            state.clearSelection()
                        } else {
                            state.handleViewportPick(hit.obj.localId)
                        }
                    },
                    viewportContentDescription = viewportContentDescription,
                    modifier = Modifier.fillMaxSize().clip(look.cardShape),
                    onMeasureReset = {
                        measurePointA = null
                        measurePointB = null
                    },
                    onMeasureSwapPins = {
                        if (measurePointA != null || measurePointB != null) {
                            val prevA = measurePointA
                            measurePointA = measurePointB
                            measurePointB = prevA
                        }
                    },
                    onMeasureAvatarSilhouetteToggle = {
                        measureShowAvatarSilhouette = !measureShowAvatarSilhouette
                    },
                    onMeasureAvatarHeightCycle = {
                        measureAvatarHeightMeters = ViewportGizmoProjector.nextAvatarHeightPreset(measureAvatarHeightMeters)
                    },
                    assetCacheManager = host?.caches,
                    localAssetStore = effectiveLocalAssetStore,
                    gridKey = gridKey,
                    projectBaseMaterialProvider = projectBaseMaterialProvider,
                    projectMeshBytesProvider = projectMeshBytesProvider,
                    projectSculptBytesProvider = projectSculptBytesProvider,
                    assetResolver = studioAssetResolver,
                    lightingPreset = lightingPreset,
                    sceneGeometryVersion = state.sceneGeometryVersion,
                    sceneTransformVersion = state.sceneTransformVersion,
                    projectAssetsVersion = retainedAssetsVersion,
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
                            fillHeight = fillViewportHeight,
                        )
                    },
                )
                if (faceDropperActive) {
                    BuildStudioFaceDropperBar(
                        onCancel = { faceDropperActive = false },
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 8.dp, start = 12.dp, end = 12.dp),
                    )
                }
            }

            OfflineBuildViewportControlBar(
                hasSelection = state.selectedLocalIds.isNotEmpty(),
                canInspectInAr = prims.isNotEmpty(),
                lightingPreset = lightingPreset,
                is2DMode = force2DFallback,
                editLinkedEnabled = state.editLinkedEnabled,
                multiSelectEnabled = state.multiSelectEnabled,
                onToggleEditLinked = { enabled -> state.toggleEditLinked(enabled) },
                onToggleMultiSelect = { enabled -> state.toggleMultiSelect(enabled) },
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

    val inspectorPane: @Composable (Modifier, Boolean) -> Unit = { paneModifier, ownVerticalScroll ->
        Column(
            modifier = paneModifier
                .then(if (ownVerticalScroll) Modifier.verticalScroll(inspectorScrollState) else Modifier)
                .testTag("offline_build_inspector_pane"),
            verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
        ) {
            // Header card with summary and unified scene Undo/Redo actions
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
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
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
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
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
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
                                horizontalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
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
                            onClick = { showLinearArray = true },
                            enabled = state.selectedLocalIds.isNotEmpty(),
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_build_array_button"),
                        ) {
                            Text(stringResource(R.string.offline_array_title))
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

                    // Project .pfs persistence toolbar (Open / Save / Queue / Recover)
                    val canQueueToOutbox = !isProjectBusy && hasSelectedAccount
                    val hasPfsOverwriteRisk = prims.isNotEmpty() || state.canUndo || persistenceState.hasUnsavedChanges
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
                    if (isProjectBusy || isExportingCollada) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("offline_build_toolbar_busy_indicator"),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            Text(
                                text = stringResource(
                                    if (isExportingCollada) {
                                        R.string.offline_build_collada_exporting_status
                                    } else {
                                        R.string.offline_grid_pfs_working_status
                                    },
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                            ThemedLinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("offline_build_toolbar_progress_bar"),
                            )
                        }
                    }
                    if (outboxStore != null && normalizedAccountScope == null) {
                        Text(
                            text = stringResource(R.string.offline_build_outbox_no_account_notice),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("offline_build_outbox_no_account_notice"),
                        )
                    }
                    ThemedFlowActionRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalSpacing = 8.dp,
                    ) {
                        if (outboxStore != null) {
                            ThemedButton(
                                enabled = canQueueToOutbox,
                                onClick = openQueueOutboxDialog,
                                variant = ThemedButtonVariant.TONAL,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("offline_build_queue_outbox_button"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.UploadFile,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.world_build_rez_studio_plan_queue_offline_button))
                            }
                        }

                        ThemedButton(
                            enabled = !isProjectBusy,
                            onClick = {
                                if (hasPfsOverwriteRisk) {
                                    pendingPfsOverwriteAction = PendingPfsOverwriteAction.OPEN
                                } else {
                                    launchOpenPfsPicker()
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
                                    if (hasPfsOverwriteRisk) {
                                        pendingPfsOverwriteAction = PendingPfsOverwriteAction.RECOVER
                                    } else {
                                        launchRecoverPfs()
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
                        val handleDeleteSelectedPrims: () -> Unit = {
                            val deleteResult = state.deleteSelectedPrimsWithResult()
                            val removed = deleteResult.deletedCount
                            val skippedLocked = deleteResult.skippedLockedCount
                            statusBanner = when {
                                removed == 0 && skippedLocked > 0 -> BuildStudioStatus(
                                    message = resources.getQuantityString(
                                        R.plurals.offline_build_delete_blocked_locked,
                                        skippedLocked,
                                        skippedLocked,
                                    ),
                                    isError = true,
                                )

                                removed > 0 && skippedLocked > 0 -> BuildStudioStatus(
                                    message = resources.getQuantityString(
                                        R.plurals.offline_build_delete_partial_locked,
                                        removed,
                                        removed,
                                        skippedLocked,
                                    ),
                                    isError = false,
                                )

                                else -> null
                            }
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
                        }
                        ThemedButton(
                            onClick = handleDeleteSelectedPrims,
                            enabled = canDelete,
                            variant = ThemedButtonVariant.OUTLINED,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error),
                            border = LocalLinkpointLook.current.borderStroke(color = if (canDelete) cs.error else cs.outlineVariant),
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
                    multiSelectEnabled = state.multiSelectEnabled,
                    canLink = state.selectedLocalIds.size >= 2,
                    effectiveSelectedIds = state.selectedLocalIds.toList(),
                    rootLocalId = state.primarySelectedId,
                    onToggleMultiSelect = { enabled -> state.toggleMultiSelect(enabled) },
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
                        val deleteResult = state.deleteSelectedPrimsWithResult()
                        val removed = deleteResult.deletedCount
                        val skippedLocked = deleteResult.skippedLockedCount
                        statusBanner = when {
                            removed == 0 && skippedLocked > 0 -> BuildStudioStatus(
                                message = resources.getQuantityString(
                                    R.plurals.offline_build_delete_blocked_locked,
                                    skippedLocked,
                                    skippedLocked,
                                ),
                                isError = true,
                            )

                            removed > 0 && skippedLocked > 0 -> BuildStudioStatus(
                                message = resources.getQuantityString(
                                    R.plurals.offline_build_delete_partial_locked,
                                    removed,
                                    removed,
                                    skippedLocked,
                                ),
                                isError = false,
                            )

                            else -> null
                        }
                    },
                    onOpenRezStudioPlan = openQueueOutboxDialog,
                    canQueueOfflineBuild = !isProjectBusy && hasSelectedAccount,
                    onStatus = setStatus,
                )

                BuildStudioTab.OBJECT -> if (selectedPrim != null) {
                    val offlineTransformFields = remember(
                        selectedPrim.localId,
                        state.revision,
                        posSizeDecimals,
                        rotDecimals,
                    ) {
                        BuildStudioTransformFields(
                            initialPosition = selectedPrim.position,
                            initialScale = selectedPrim.scale,
                            initialRotation = selectedPrim.rotation.toEulerDegrees(),
                            posSizeDecimals = posSizeDecimals,
                            rotDecimals = rotDecimals,
                        )
                    }
                    LaunchedEffect(
                        state,
                        selectedPrim.localId,
                        offlineTransformFields,
                        posSizeDecimals,
                        rotDecimals,
                    ) {
                        snapshotFlow { state.liveTransformVersion }
                            .drop(1)
                            .collect {
                                val livePrim = state.scene.get(selectedPrim.localId) ?: return@collect
                                offlineTransformFields.applySnapshot(
                                    snapshot = BuildObjectSnapshot(
                                        position = livePrim.position,
                                        rotationEulerDeg = livePrim.rotation.toEulerDegrees(),
                                        scale = livePrim.scale,
                                        params = livePrim.params,
                                        texture = BuildTextureSnapshot.from(livePrim.textures),
                                        features = BuildFeaturesSnapshot.from(livePrim),
                                        flags = BuildObjectFlagsSnapshot.fromUpdateFlags(livePrim.updateFlags),
                                        sale = BuildSaleSnapshot(
                                            saleType = 0,
                                            salePrice = 0,
                                        ),
                                        kind = BuildEditKind.TRANSFORM,
                                        sculpt = livePrim.sculpt,
                                    ),
                                    posSizeDecimals = posSizeDecimals,
                                    rotDecimals = rotDecimals,
                                )
                            }
                    }
                    val offlineExtendedFields = remember(selectedPrim.localId, state.revision) {
                        createBuildStudioExtendedFields(
                            restoredSnapshot = null,
                            baselineObject = selectedPrim,
                            inspectInfo = selectedInspectInfo,
                        )
                    }
                    BuildStudioObjectTab(
                        backend = backend,
                        selectedObject = selectedPrim,
                        liveSelectedObject = selectedPrim,
                        effectiveSelectedIds = state.selectedLocalIds.toList(),
                        propsMap = propsMap,
                        inspectInfo = selectedInspectInfo,
                        gridSettings = state.gridSettings,
                        posSizeDecimals = posSizeDecimals,
                        rotDecimals = rotDecimals,
                        isChildPrim = selectedPrim.parentId != 0L,
                        isObjectLocked = state.isPrimLocked(selectedPrim.localId),
                        transformFields = offlineTransformFields,
                        extendedFields = offlineExtendedFields,
                        onSelectTab = { activeTab = it },
                        onRecordEditTransition = { _, _, _ -> },
                        onStatus = setStatus,
                        host = null,
                        onUpdateGridSettings = { transform ->
                            state.updateGridSettings(transform(state.gridSettings))
                        },
                    )
                }

                BuildStudioTab.PERMISSIONS -> if (selectedPrim != null) {
                    BuildStudioPermissionsTab(
                        backend = backend,
                        selectedObject = selectedPrim,
                        inspectInfo = selectedInspectInfo,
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
                    var offlineSculptInfo by remember(selectedPrim.localId, state.revision) {
                        mutableStateOf(selectedPrim.sculpt)
                    }
                    BuildStudioShapeTab(
                        backend = backend,
                        selectedObject = selectedPrim,
                        shapeParams = offlineShapeParams,
                        onShapeParamsChange = { offlineShapeParams = it },
                        sculptInfo = offlineSculptInfo,
                        onSculptInfoChange = { offlineSculptInfo = it },
                        shapeClipboard = copiedShape,
                        onShapeClipboardChange = { copiedShape = it },
                        canModifyObject = !state.isPrimLocked(selectedPrim.localId),
                        assetDisplayNames = assetDisplayNames,
                        historyRevision = state.revision.toInt(),
                        onOpenAssetPicker = openOfflineAssetPicker,
                        onRecordShapeEdit = { _, _ -> },
                        onStatus = setStatus,
                    )
                }

                BuildStudioTab.TEXTURE -> if (selectedPrim != null) {
                    val offlineExtendedFields = remember(selectedPrim.localId, state.revision) {
                        createBuildStudioExtendedFields(
                            restoredSnapshot = null,
                            baselineObject = selectedPrim,
                            inspectInfo = selectedInspectInfo,
                        )
                    }
                    BuildStudioTextureTab(
                        backend = backend,
                        selectedObject = selectedPrim,
                        effectiveSelectedIds = state.selectedLocalIds.toList(),
                        isTextureTabActive = activeTab == BuildStudioTab.TEXTURE,
                        initialFaceIndex = state.selectedFaceIndex,
                        extendedFields = offlineExtendedFields,
                        historyRevision = state.revision.toInt(),
                        copiedFace = copiedFace,
                        onCopiedFaceChange = { copiedFace = it },
                        capabilities = emptyMap(),
                        assetDisplayNames = assetDisplayNames,
                        canModifyObject = !state.isPrimLocked(selectedPrim.localId),
                        readOnlyMsg = stringResource(R.string.world_build_studio_features_read_only),
                        onOpenAssetPicker = openOfflineAssetPicker,
                        onRecordTextureEdit = { _, _ -> },
                        onStartFaceDropper = { faceDropperActive = true },
                        onStatus = setStatus,
                        onClose = {},
                        host = host,
                        localTextureStore = effectiveTextureStore,
                        onApplyLocalTextureOverride = { localId, faceIdx, textureId ->
                            state.updateFaceAppearance(localId, faceIdx) {
                                it.copy(textureId = textureId)
                            } != null
                        },
                        onClearLocalTextureOverride = { localId, faceIdx ->
                            val _ = state.updateFaceAppearance(localId, faceIdx) {
                                it.copy(textureId = FaceAppearance.BLANK_ID)
                            }
                        },
                        offlineBaseMaterialLookup = resolvedOfflineBaseMaterialLookup,
                        onSceneVersionRefresh = { state.notifySceneVersionChanged() },
                    )
                }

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
                            if (outcome.skippedLockedCount > 0 && outcome.eligibleLinksetCount == 0) {
                                BuildStudioStatus(
                                    message = resources.getQuantityString(
                                        R.plurals.world_build_align_all_locked,
                                        outcome.skippedLockedCount,
                                        outcome.skippedLockedCount,
                                    ),
                                    isError = true,
                                )
                            } else if (outcome.skippedLockedCount > 0) {
                                BuildStudioStatus(
                                    message = resources.getQuantityString(
                                        R.plurals.world_build_align_already_aligned_with_skipped,
                                        outcome.skippedLockedCount,
                                        outcome.skippedLockedCount,
                                    ),
                                    isError = false,
                                )
                            } else {
                                BuildStudioStatus(
                                    message = resources.getString(R.string.world_build_align_already_aligned),
                                    isError = false,
                                )
                            }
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
    val structuralHeightDp = if (windowLayoutClass != WindowLayoutClass.DEFAULT) {
        windowLayoutClass.heightDp
    } else if (windowContainerSize.height > 0) {
        with(composeDensity) { windowContainerSize.height.toDp().value }
    } else {
        windowLayoutClass.heightDp
    }
    val splitMode = resolveOfflineBuildStudioSplitMode(
        maxWidthDp = maxWidthDp,
        posture = posture,
        windowLayoutClass = windowLayoutClass,
        splitSelection = splitSelection,
        inSplitCockpitPane = LocalInSplitCockpitPane.current,
    )
    val useUnifiedCompactScroll = splitMode == SplitCockpitMode.NONE &&
        (structuralHeightDp < 440f || app.linkpoint.viewer.theme.currentEffectiveFontScale() >= 1.5f)
    val fillViewportHeight = splitMode != SplitCockpitMode.NONE
    val focusCoordinator = remember { BuildStudioFocusCoordinator() }
    val layoutTransitionKey = splitMode to useUnifiedCompactScroll
    var lastSettledLayoutKey by remember { mutableStateOf(layoutTransitionKey) }
    if (lastSettledLayoutKey != layoutTransitionKey) {
        focusCoordinator.isLayoutTransitioning = true
    }
    LaunchedEffect(splitMode, useUnifiedCompactScroll) {
        if (lastSettledLayoutKey != layoutTransitionKey) {
            val _ = runCatching { focusCoordinator.activeFocusRequester?.requestFocus() }
            lastSettledLayoutKey = layoutTransitionKey
            focusCoordinator.isLayoutTransitioning = false
        }
    }
    val currentViewportPane by rememberUpdatedState(viewportPane)
    val currentInspectorPane by rememberUpdatedState(inspectorPane)
    val movableViewportPane = remember {
        movableContentOf<Modifier, Boolean> { paneModifier, fillViewport ->
            currentViewportPane(paneModifier, fillViewport)
        }
    }
    val movableInspectorPane = remember {
        movableContentOf<Modifier, Boolean> { paneModifier, ownVerticalScroll ->
            currentInspectorPane(paneModifier, ownVerticalScroll)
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
            if (useUnifiedCompactScroll) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(inspectorScrollState)
                        .testTag("offline_build_split_compact"),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    movableViewportPane(Modifier.fillMaxWidth(), false)
                    movableInspectorPane(Modifier.fillMaxWidth(), false)
                }
            } else {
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
                        movableViewportPane(paneModifier, fillViewportHeight)
                    },
                    secondaryContent = { paneModifier ->
                        movableInspectorPane(paneModifier, true)
                    },
                )
            }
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
    inSplitCockpitPane: Boolean = false,
): SplitCockpitMode = when {
    inSplitCockpitPane ||
        splitSelection?.isSplitSecondaryPaneVisible == true ||
        splitSelection?.isSplitDetailPaneActive == true -> SplitCockpitMode.NONE

    posture.isTabletop -> SplitCockpitMode.TABLETOP

    posture.isBook -> SplitCockpitMode.BOOK

    windowLayoutClass.canUseInternalTwoPaneSplit(
        containerWidthDp = maxWidthDp.dp,
        splitSelection = splitSelection,
        inSplitCockpitPane = inSplitCockpitPane,
    ) -> SplitCockpitMode.WIDE_HORIZONTAL

    else -> SplitCockpitMode.NONE
}

private class BuildStudioFocusCoordinator {
    var activeFocusRequester: FocusRequester? = null
    var activeFocusKey: Any? = null
    var isLayoutTransitioning: Boolean = false
}

private val LocalBuildStudioFocusCoordinator = compositionLocalOf<BuildStudioFocusCoordinator?> { null }

@Composable
internal fun Modifier.preserveBuildStudioFocus(focusKey: Any? = null): Modifier {
    val coordinator = LocalBuildStudioFocusCoordinator.current ?: return this
    val requester = remember { FocusRequester() }
    DisposableEffect(coordinator, requester, focusKey) {
        if (focusKey != null && coordinator.activeFocusKey == focusKey) {
            coordinator.activeFocusRequester = requester
            val _ = runCatching { requester.requestFocus() }
        }
        onDispose {
            if (coordinator.activeFocusRequester === requester) {
                coordinator.activeFocusRequester = null
            }
            if (focusKey != null && coordinator.activeFocusKey == focusKey && !coordinator.isLayoutTransitioning) {
                coordinator.activeFocusKey = null
            }
        }
    }
    return this
        .focusRequester(requester)
        .onFocusChanged { focusState ->
            if (focusState.isFocused) {
                coordinator.activeFocusRequester = requester
                coordinator.activeFocusKey = focusKey
            } else if (coordinator.activeFocusRequester === requester && !coordinator.isLayoutTransitioning) {
                coordinator.activeFocusRequester = null
                if (coordinator.activeFocusKey == focusKey) {
                    coordinator.activeFocusKey = null
                }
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
    fillHeight: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    ThemedCard(
        modifier = (if (fillHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
            .testTag("offline_build_viewport_fallback_card"),
    ) {
        Column(
            modifier = (if (fillHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
                .verticalScroll(rememberScrollState())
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
                maxLines = if (app.linkpoint.viewer.theme.currentEffectiveFontScale() >= COMPACT_FONT_SCALE_BREAKPOINT) 1 else 2,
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
    editLinkedEnabled: Boolean = false,
    multiSelectEnabled: Boolean = false,
    onToggleEditLinked: ((Boolean) -> Unit)? = null,
    onToggleMultiSelect: ((Boolean) -> Unit)? = null,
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

    LinkpointHorizontalScrollStrip(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("offline_build_viewport_controls"),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        verticalAlignment = Alignment.CenterVertically,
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
        if (onToggleEditLinked != null) {
            ThemedHudChip(
                label = stringResource(R.string.world_build_studio_edit_linked),
                icon = LinkpointIcons.Action.LinkSlurl,
                checked = editLinkedEnabled,
                onClick = { onToggleEditLinked(!editLinkedEnabled) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_build_edit_linked_toggle"),
            )
        }
        if (onToggleMultiSelect != null) {
            ThemedHudChip(
                label = stringResource(R.string.world_build_studio_multi_select),
                icon = LinkpointIcons.Action.SelectChecked,
                checked = multiSelectEnabled,
                onClick = { onToggleMultiSelect(!multiSelectEnabled) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_build_multi_select_toggle"),
            )
        }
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
    meshBytesProvider: (UUID) -> ByteArray?,
    sculptBytesProvider: (UUID) -> ByteArray?,
    decodedMeshProvider: (UUID, String?) -> LlMesh.Decoded?,
    decodedSculptProvider: (UUID) -> J2kImage?,
    baseMaterialProvider: (UUID) -> GltfMaterial?,
    materialOverridesProvider: (Long) -> Map<Int, MaterialOverride>?,
    localTextureExists: (UUID) -> Boolean,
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
    var isInspectingFaces by remember(targetPrims, exportFormat) { mutableStateOf(targetPrims.isNotEmpty()) }
    var faceLimitWarnings by remember(targetPrims, exportFormat) { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(targetPrims, exportFormat) {
        if (targetPrims.isEmpty()) {
            faceLimitWarnings = emptyList()
            isInspectingFaces = false
            return@LaunchedEffect
        }
        isInspectingFaces = true
        faceLimitWarnings = emptyList()
        val warnings = try {
            withContext(Dispatchers.IO) {
                OfflineColladaExportHelper.inspectFaceLimitWarnings(
                    prims = targetPrims,
                    meshBytesProvider = meshBytesProvider,
                    sculptBytesProvider = sculptBytesProvider,
                    decodedMeshProvider = decodedMeshProvider,
                    decodedSculptProvider = decodedSculptProvider,
                    baseMaterialProvider = baseMaterialProvider,
                    materialOverridesProvider = materialOverridesProvider,
                    format = exportFormat,
                    localTextureExists = localTextureExists,
                )
            }
        } finally {
            isInspectingFaces = false
        }
        faceLimitWarnings = warnings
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
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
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

            if (isInspectingFaces) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("offline_build_collada_face_inspecting"),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Text(
                        text = stringResource(R.string.offline_build_collada_inspecting_faces),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ThemedLinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else if (faceLimitWarnings.isNotEmpty()) {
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
