package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.LocalTextureStore
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.model.DefaultCreationPermissions
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.scene.AssetStreamingTier
import app.linkpoint.core.scene.BuildCoordinateFrame
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.EditableStudioMesh
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.PrimMesh
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.viewer.BuildShapeClipboard
import app.linkpoint.viewer.BuildTransformClipboard
import app.linkpoint.viewer.LocalGridRuntime
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.OfflineBuildStudioController
import app.linkpoint.viewer.OfflineBuildStudioPersistenceState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ViewerHostLocalTextureController
import app.linkpoint.viewer.data.OfflineOutboxResult
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.viewerStringResource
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
import java.util.UUID

private enum class PendingPfsOverwriteAction {
    OPEN,
    RECOVER,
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
fun OfflineBuildStudioScreen(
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
    onRequestExit: (() -> Unit)? = null,
) {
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
    val renderSettings = rememberHostStudioRenderSettings(host)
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
    var fallbackRetainedBundledAssets by remember { mutableStateOf<Map<UUID, PfsBundledAsset>>(emptyMap()) }
    var fallbackRetainedAssetsVersion by remember { mutableIntStateOf(0) }
    val controllerRetainedAssetsVersion by if (controller != null) {
        controller.retainedAssetsVersion.collectAsStateWithLifecycle()
    } else {
        remember { mutableIntStateOf(0) }
    }
    val retainedAssetsVersion = controllerRetainedAssetsVersion + fallbackRetainedAssetsVersion
    val currentFallbackPbrMaterials by rememberUpdatedState(fallbackRetainedPbrMaterials)
    val currentFallbackBundledAssets by rememberUpdatedState(fallbackRetainedBundledAssets)
    val currentDeviceTier by rememberUpdatedState(deviceTier)

    val projectBaseMaterialProvider: (UUID) -> GltfMaterial? = remember(controller) {
        { matId: UUID ->
            controller?.retainedPbrMaterial(matId) ?: currentFallbackPbrMaterials[matId]
        }
    }
    val projectMeshBytesProvider: (UUID) -> ByteArray? = remember(controller) {
        { assetId: UUID ->
            val asset = controller?.retainedNonTextureAsset(assetId)
                ?: currentFallbackBundledAssets[assetId]
            asset?.takeIf { it.kind == PfsAssetKind.MESH }?.bytes
        }
    }
    val projectSculptBytesProvider: (UUID) -> ByteArray? = remember(controller) {
        { assetId: UUID ->
            val asset = controller?.retainedNonTextureAsset(assetId)
                ?: currentFallbackBundledAssets[assetId]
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

    val resolvedOfflineBaseMaterialLookup: suspend (UUID) -> GltfMaterial? = rememberOfflineBaseMaterialLookup(
        explicitLookup = offlineBaseMaterialLookup,
        controllerKey = controller,
        host = host,
        gridKey = gridKey,
        projectBaseMaterialProvider = projectBaseMaterialProvider,
    )
    val offlineMaterialEnv = rememberOfflineBuildMaterialEnvironment(
        textureStore = effectiveTextureStore,
        deviceTier = deviceTier,
        host = host,
        projectBaseMaterialProvider = projectBaseMaterialProvider,
        resolvedBaseMaterialPeek = studioAssetResolver::peekBaseMaterial,
        asyncBaseMaterialLookup = resolvedOfflineBaseMaterialLookup,
        meshPeek = studioAssetResolver::peekMesh,
        onApplyLocalTextureOverride = { localId, faceIdx, textureId -> state.updateFaceAppearance(localId, faceIdx) { it.copy(textureId = textureId) } != null },
        onClearLocalTextureOverride = { localId, faceIdx -> val _ = state.updateFaceAppearance(localId, faceIdx) { it.copy(textureId = FaceAppearance.BLANK_ID) } },
    )
    var activeAssetPicker by rememberSaveable(stateSaver = OfflineAssetPickerRequestSaver) {
        mutableStateOf<OfflineAssetPickerRequest?>(null)
    }
    val unsupportedOfflineAssetPickerMsg =
        viewerStringResource("offline_build_asset_picker_textures_only", "Offline browsing supports local textures only.")
    val registerAsActiveEngine: ((RenderMemoryTrimmable) -> Unit)? = remember(host) {
        host?.let { h -> { engine -> h.registerActiveRenderEngine(engine) } }
    }
    val unregisterAsActiveEngine: ((RenderMemoryTrimmable) -> Unit)? = remember(host) {
        host?.let { h -> { engine -> h.unregisterActiveRenderEngine(engine) } }
    }
    val prepareHostEnginesForLaunch: ((DeviceTier, MemoryBudgetProfile) -> Unit)? = remember(host) {
        host?.let { h ->
            { tier, profile ->
                val _ = h.prepareForOverlayRenderEngine(deviceTier = tier, profile = profile)
            }
        }
    }

    val studioSession = remember(state, studioAssetResolver) {
        OfflineBuildStudioSession(
            scene = state.scene,
            localMeshResolver = studioAssetResolver::peekMesh,
            localSculptResolver = studioAssetResolver::peekSculpt,
            editableMeshProvider = state::peekEditableMesh,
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
    var arrayGhostPreview by remember { mutableStateOf<app.linkpoint.core.scene.ProceduralArrayGhostPreview?>(null) }
    var createPreset by rememberSaveable { mutableStateOf(OfflinePrimShapePreset.BOX) }
    var showWeightBreakdown by rememberSaveable { mutableStateOf(false) }
    var showBudgetControls by rememberSaveable { mutableStateOf(false) }
    var customBudgetInput by rememberSaveable { mutableStateOf("") }
    var showLinearArray by rememberSaveable { mutableStateOf(false) }
    var showColladaExportDialog by rememberSaveable { mutableStateOf(false) }
    var editingOfflineScriptTarget by remember { mutableStateOf<OfflineTaskContentTarget?>(null) }
    var viewingOfflineNotecardTarget by remember { mutableStateOf<OfflineTaskContentTarget?>(null) }
    var editingOfflineNotecardTarget by remember { mutableStateOf<OfflineTaskContentTarget?>(null) }
    var arInspectorSubject by remember { mutableStateOf<ArSpatialInspectorSubject?>(null) }
    var statusBanner by remember { mutableStateOf<BuildStudioStatus?>(null) }
    var copiedFace by remember { mutableStateOf<CopiedFaceParameters?>(null) }
    var faceDropperActive by remember(state, accountScope, gridKey) { mutableStateOf(false) }
    var copiedShape by remember { mutableStateOf(BuildShapeClipboard()) }
    var copiedTransform by remember { mutableStateOf(BuildTransformClipboard()) }
    val activeTransformClipboard = if (host != null) {
        host.buildTransformClipboard.collectAsStateWithLifecycle().value
    } else {
        copiedTransform
    }
    val updateTransformClipboard: (BuildTransformClipboard) -> Unit = { next ->
        if (host != null) {
            host.buildTransformClipboard.value = next
        } else {
            copiedTransform = next
        }
    }
    var fallbackDefaultCreationPermissions by remember(state) { mutableStateOf(state.defaultCreationPermissions) }
    val activeDefaultCreationPermissions = if (host != null) {
        host.defaultCreationPermissions.collectAsStateWithLifecycle().value
    } else {
        fallbackDefaultCreationPermissions
    }
    SideEffect {
        state.updateDefaultCreationPermissions(activeDefaultCreationPermissions)
    }
    val updateDefaultCreationPermissions: ((DefaultCreationPermissions) -> DefaultCreationPermissions) -> Unit = { transform ->
        if (host != null) {
            host.updateDefaultCreationPermissions(transform)
            state.updateDefaultCreationPermissions(host.defaultCreationPermissions.value)
        } else {
            val next = transform(fallbackDefaultCreationPermissions).sanitized()
            fallbackDefaultCreationPermissions = next
            state.updateDefaultCreationPermissions(next)
        }
    }
    var pendingPfsOverwriteAction by rememberSaveable { mutableStateOf<PendingPfsOverwriteAction?>(null) }
    var showOutboxQueueDialog by rememberSaveable { mutableStateOf(false) }
    var isQueueingToOutbox by remember { mutableStateOf(false) }
    val normalizedAccountScope = accountScope?.trim()?.takeIf { it.isNotEmpty() }
    val swatchSession = remember(state, normalizedAccountScope, gridKey) { BuildStudioMaterialSwatchSession() }
    val hasSelectedAccount = normalizedAccountScope != null && outboxStore != null
    val fileLaunchers = rememberOfflineBuildStudioFileLaunchers(
        controller = controller,
        state = state,
        host = host,
        tierDefaults = tierDefaults,
        effectiveLocalAssetStore = effectiveLocalAssetStore,
        effectiveTextureStore = effectiveTextureStore,
        currentFallbackPbrMaterials = { currentFallbackPbrMaterials },
        currentFallbackBundledAssets = { currentFallbackBundledAssets },
        onFallbackAssetsRestored = { restoredPbrMaterials, restoredBundledAssets ->
            fallbackRetainedPbrMaterials = restoredPbrMaterials
            fallbackRetainedBundledAssets = restoredBundledAssets
            fallbackRetainedAssetsVersion++
        },
        resolvedOfflineBaseMaterialLookup = resolvedOfflineBaseMaterialLookup,
        onStatusBannerChange = { statusBanner = it },
    )
    val isProjectBusy = fileLaunchers.pfsWorking || persistenceState.isWorking || isQueueingToOutbox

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
    val openOfflineAssetPicker: (Int, String, Long, Int, OfflineAssetPickerSlot) -> Unit =
        { assetType, title, primLocalId, faceIndex, slot ->
            if (isOfflineAssetPickerSupported(assetType)) {
                activeAssetPicker = OfflineAssetPickerRequest(
                    assetType = assetType,
                    title = title,
                    primLocalId = primLocalId,
                    faceIndex = faceIndex,
                    slot = slot,
                )
            } else {
                activeAssetPicker = null
                setStatus(unsupportedOfflineAssetPickerMsg, true)
            }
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
    val selectedPrim = state.primarySelectedPrim()
    val selectedInspectInfo = selectedPrim?.let { state.inspectInfoFor(it.localId) }
    val posSizeDecimals = state.gridSettings.decimalPrecision
    val rotDecimals = if (state.gridSettings.decimalPrecision == BuildGridSettings.DEFAULT_DECIMAL_PRECISION) {
        1
    } else {
        state.gridSettings.decimalPrecision
    }
    val objectEditGuard = rememberOfflineBuildStudioObjectEditGuard(
        state = state,
        selectedPrim = selectedPrim,
        posSizeDecimals = posSizeDecimals,
        rotDecimals = rotDecimals,
        onRequestExit = onRequestExit,
    )
    val runGuardedAction = objectEditGuard.runGuardedAction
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
        state.subObjectEditLocalId,
        state.subObjectEditMode,
        state.selectedSubObjectIds,
        state.editedMeshRevision,
    ) {
        val subObjectActive = state.isSubObjectEditActive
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
            subObjectMode = subObjectActive,
            subObjectLocalId = if (subObjectActive) state.subObjectEditLocalId else null,
            subObjectPivotWorld = if (subObjectActive) state.activeSubObjectCentroidWorld() else null,
            showLightRadius = state.gridSettings.showLightRadius,
            showHiddenSelection = state.gridSettings.showHiddenSelection,
        )
    }

    val gizmoCallbacks = remember(state) {
        ViewportGizmoCallbacks(
            onBuildTransformApply = transform@{ updates, isFinal, beforePositions ->
                if (gizmoMode == GizmoMode.MEASURE) return@transform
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
            onSubObjectTranslate = { _, localDelta, isFinal ->
                val _ = state.applySubObjectTranslation(localDelta, isFinal)
            },
            onSubObjectTranslateCancel = {
                state.cancelSubObjectTranslation()
            },
        )
    }

    val openQueueOutboxDialog: () -> Unit = {
        when {
            !hasSelectedAccount -> {
                statusBanner = BuildStudioStatus(
                    message = ctx.getString(ViewerResourceBridge.stringResByName("offline_build_outbox_no_account_notice", "Select a saved account in Offline Companion Hub before queueing builds to the Outbox.")),
                    isError = true,
                )
            }

            prims.isEmpty() -> {
                statusBanner = BuildStudioStatus(
                    message = ctx.getString(ViewerResourceBridge.stringResByName("offline_build_outbox_error_empty_scene", "Add at least one prim before queueing to the Offline Outbox.")),
                    isError = true,
                )
            }

            else -> {
                runGuardedAction {
                    statusBanner = null
                    showOutboxQueueDialog = true
                }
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
                        message = ctx.getString(ViewerResourceBridge.stringResByName("offline_build_outbox_no_account_notice", "Select a saved account in Offline Companion Hub before queueing builds to the Outbox.")),
                        isError = true,
                    )
                } else {
                    showOutboxQueueDialog = false
                    isQueueingToOutbox = true
                    statusBanner = null
                    val _ = scope.launch {
                        try {
                            val project = withContext(Dispatchers.IO) {
                                if (controller != null) {
                                    controller.snapshotProject(request.projectName)
                                } else {
                                    buildFallbackPrimforgeProject(
                                        projectName = request.projectName,
                                        state = state,
                                        textureStore = effectiveTextureStore,
                                        retainedPbrMaterials = currentFallbackPbrMaterials,
                                        retainedBundledAssets = currentFallbackBundledAssets,
                                        baseMaterialLookup = resolvedOfflineBaseMaterialLookup,
                                    )
                                }
                            }
                            if (project.prims.isEmpty()) {
                                statusBanner = BuildStudioStatus(
                                    message = ctx.getString(ViewerResourceBridge.stringResByName("offline_build_outbox_error_empty_scene", "Add at least one prim before queueing to the Offline Outbox.")),
                                    isError = true,
                                )
                                return@launch
                            }
                            val resolvedOutboxTierDefaults = outboxTierDefaults
                                ?: host?.prefs?.deviceTierDefaults
                                ?: tierDefaults
                            val freeSpaceProvider: (File) -> Long = outboxStagingFreeSpaceBytesProvider
                                ?: { dir -> allocatableSpaceBytesForStaging(ctx, dir) }
                            val enqueueResult = withContext(Dispatchers.IO) {
                                val writeArchive = prepareBoundedOfflineOutboxArchiveWriter(
                                    filesDir = ctx.filesDir,
                                    project = project,
                                    outboxStore = store,
                                    maxTotalBytes = resolvedOutboxTierDefaults.offlineOutboxStagedBuildsMaxBytes,
                                    minFreeSpaceBytes = resolvedOutboxTierDefaults.offlineOutboxBuildsMinFreeDiskBytes,
                                    freeSpaceProvider = freeSpaceProvider,
                                )
                                store.stageAndEnqueueStudioBuild(
                                    accountScope = scopeKey,
                                    projectId = project.manifest.projectId,
                                    projectName = request.projectName,
                                    targetRegionName = request.targetRegionName,
                                    targetRegionHandle = null,
                                    targetParcelName = null,
                                    uploadBundledAssets = request.uploadBundledAssets,
                                    approvedUploadFeeLinden = null,
                                    conflictResolution = request.conflictResolution,
                                    writeArchive = writeArchive,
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
                                            ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_queued_offline_status", "Queued \"%1\$s\" in Offline Outbox for sync on reconnect."),
                                            request.projectName,
                                        ),
                                        isError = false,
                                    )
                                }

                                is OfflineOutboxResult.Error -> {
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
                            throw ce
                        } catch (stagingFailure: OfflineOutboxBuildStagingException) {
                            val errMsg = when (stagingFailure.reason) {
                                OfflineOutboxBuildStagingFailureReason.INSUFFICIENT_FREE_SPACE ->
                                    resources.getString(ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_queue_insufficient_space", "Not enough free device storage to queue this studio build offline."))

                                OfflineOutboxBuildStagingFailureReason.QUOTA_EXCEEDED ->
                                    resources.getString(ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_queue_quota_exceeded", "Queued studio build storage limit reached. Sync or discard queued builds to free space."))

                                OfflineOutboxBuildStagingFailureReason.IO_ERROR ->
                                    resources.getString(ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_queue_stage_failed", "Could not stage this studio build for offline sync."))
                            }
                            statusBanner = BuildStudioStatus(
                                message = errMsg,
                                isError = true,
                            )
                        } catch (e: Exception) {
                            statusBanner = BuildStudioStatus(
                                message = ctx.getString(
                                    ViewerResourceBridge.stringResByName("shell_dest_pfs_failed", "Project operation failed: %1\$s"),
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

    if (objectEditGuard.pendingDiscardAction != null) {
        OfflineBuildStudioDiscardEditsDialog(
            onConfirm = objectEditGuard.confirmDiscard,
            onDismiss = objectEditGuard.dismissDiscard,
        )
    }

    val activeOverwriteAction = pendingPfsOverwriteAction
    if (activeOverwriteAction != null) {
        val isRecover = activeOverwriteAction == PendingPfsOverwriteAction.RECOVER
        ThemedDialog(
            title = stringResource(
                if (isRecover) {
                    ViewerResourceBridge.stringResByName("offline_grid_pfs_overwrite_recover_title", "Recover saved project?")
                } else {
                    ViewerResourceBridge.stringResByName("offline_grid_pfs_overwrite_open_title", "Replace current scene?")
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
                    Text(viewerStringResource("action_cancel", "Cancel"))
                }
            },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        pendingPfsOverwriteAction = null
                        if (isRecover) {
                            fileLaunchers.launchRecoverPfs(true)
                        } else {
                            fileLaunchers.launchOpenPfsPicker()
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_pfs_overwrite_confirm"),
                ) {
                    Text(
                        stringResource(
                            if (isRecover) {
                                ViewerResourceBridge.stringResByName("offline_grid_pfs_overwrite_confirm_recover", "Recover & Replace")
                            } else {
                                ViewerResourceBridge.stringResByName("offline_grid_pfs_overwrite_confirm_open", "Open & Replace")
                            },
                        ),
                    )
                }
            },
        ) {
            val contentCs = MaterialTheme.colorScheme
            Text(
                text = stringResource(
                    if (isRecover) {
                        ViewerResourceBridge.stringResByName("offline_grid_pfs_overwrite_recover_message", "Recovering from autosave replaces the current scene, clears undo history, and overwrites uncommitted edits.")
                    } else {
                        ViewerResourceBridge.stringResByName("offline_grid_pfs_overwrite_open_message", "Opening a .pfs project replaces the current scene, clears undo history, and overwrites your autosave.")
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("offline_build_pfs_overwrite_dialog"),
            )
        }
    }

    if (showColladaExportDialog) {
        val exportStreamingTier = AssetStreamingTier.fromDeviceTier(deviceTier)
        OfflineColladaExportDialog(
            allPrims = prims,
            selectedLocalIds = state.selectedLocalIds,
            isExporting = fileLaunchers.isExportingCollada,
            meshBytesProvider = exportMeshBytesProvider,
            sculptBytesProvider = exportSculptBytesProvider,
            decodedMeshProvider = studioAssetResolver::peekMesh,
            decodedSculptProvider = studioAssetResolver::peekSculpt,
            editableMeshProvider = state::peekEditableMesh,
            baseMaterialProvider = exportBaseMaterialProvider,
            materialOverridesProvider = state.scene::overridesFor,
            localTextureExists = effectiveLocalAssetStore::hasPng,
            maxMeshInflatedBytes = exportStreamingTier.meshMaxInflatedBytes,
            maxSculptSourcePixels = exportStreamingTier.sculptMaxSourcePixels,
            onDismiss = { showColladaExportDialog = false },
            onConfirmExport = { targetPrims, format, policy ->
                showColladaExportDialog = false
                fileLaunchers.clearStagedExport(true)
                fileLaunchers.setExportingCollada(true)
                statusBanner = null
                val _ = scope.launch {
                    val activeStreamingTier = AssetStreamingTier.fromDeviceTier(currentDeviceTier)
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
                                editableMeshProvider = state::peekEditableMesh,
                                baseMaterialProvider = exportBaseMaterialProvider,
                                materialOverridesProvider = state.scene::overridesFor,
                                maxMeshInflatedBytes = activeStreamingTier.meshMaxInflatedBytes,
                                maxSculptSourcePixels = activeStreamingTier.sculptMaxSourcePixels,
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
                        fileLaunchers.setExportingCollada(false)
                    }
                    stagedResult.fold(
                        onSuccess = { staged ->
                            fileLaunchers.launchStagedColladaExport(staged, format)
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
        FeatureBuildStudioHostBridge.modals.ArSpatialInspector(
            subject = subject,
            onDismiss = { arInspectorSubject = null },
            host = host,
            deviceTier = deviceTier,
            memoryBudgetProfile = memoryBudgetProfile,
            gridKey = gridKey,
            filamentApiPreference = filamentApiPreference,
        )
    }

    val viewportContentDescription = viewerStringResource("offline_build_studio_viewport_cd", "Offline Build Studio 3D viewport")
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
                    .adaptiveViewportMaxHeight(
                        viewportFraction = 0.28f,
                        minHeight = 96.dp,
                        minCapFloor = 120.dp,
                        fallbackMaxHeight = 160.dp,
                    )
            } else {
                Modifier
                    .fillMaxWidth()
                    .adaptiveViewportMaxHeight(
                        viewportFraction = 0.34f,
                        minHeight = 188.dp,
                        minCapFloor = 140.dp,
                        fallbackMaxHeight = 220.dp,
                    )
            }
            Box(modifier = viewportModifier) {
                OfflineBuildStudioViewport(
                    session = studioSession,
                    deviceTier = deviceTier,
                    memoryBudgetProfile = memoryBudgetProfile,
                    cameraState = cameraState,
                    onCameraChange = { cameraState = it },
                    arrayGhostPreview = arrayGhostPreview,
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
                        when (
                            resolveOfflineBuildStudioPickAction(
                                faceDropperActive = faceDropperActive,
                                copySelectionEnabled = state.copySelectionEnabled,
                                gizmoMode = gizmoMode,
                                hasSelection = state.selectedLocalIds.isNotEmpty(),
                                hasHit = hit != null,
                            )
                        ) {
                            OfflineBuildStudioPickAction.SAMPLE_FACE_SWATCH -> {
                                hit?.let { resolvedHit ->
                                    faceDropperActive = false
                                    statusBanner = sampleOfflineBuildStudioFaceSwatch(
                                        ctx = ctx,
                                        state = state,
                                        swatchSession = swatchSession,
                                        hitObj = resolvedHit.obj,
                                        hitFaceIndex = resolvedHit.faceIndex,
                                        baseMaterialLookup = projectBaseMaterialProvider,
                                    )
                                }
                            }

                            OfflineBuildStudioPickAction.COPY_SELECTION_TO_SURFACE -> {
                                hit?.let { resolvedHit ->
                                    val copied = backend.duplicateObjectsOnRay(
                                        localIds = state.selectedLocalIds.toList(),
                                        rayStart = cameraState.eyePosition(),
                                        rayEnd = resolvedHit.worldPoint,
                                        rayTargetId = resolvedHit.fullId ?: resolvedHit.obj.fullId,
                                        surfaceNormal = resolvedHit.normal,
                                        bypassRaycast = false,
                                        rayEndIsIntersection = true,
                                        copyCenters = state.copySelectionCenterCopy,
                                        copyRotates = state.copySelectionRotateCopy,
                                        onError = { setStatus(it, true) },
                                    )
                                    if (copied) {
                                        setStatus(resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_status_copied_selection", "Copied selection onto surface")), false)
                                        if (!state.copySelectionKeepTool) {
                                            state.toggleCopySelection(false)
                                        }
                                    }
                                }
                            }

                            OfflineBuildStudioPickAction.PIN_MEASURE_POINT -> {
                                hit?.let { resolvedHit ->
                                    pinMeasurePoint(resolvedHit.worldPoint)
                                }
                            }

                            OfflineBuildStudioPickAction.CLEAR_SELECTION -> {
                                runGuardedAction { state.clearSelection() }
                            }

                            OfflineBuildStudioPickAction.SELECT_PRIM -> {
                                hit?.let { resolvedHit ->
                                    if (resolvedHit.obj.localId != selectedPrim?.localId) {
                                        runGuardedAction { state.handleViewportPick(resolvedHit.obj.localId) }
                                    } else {
                                        state.handleViewportPick(resolvedHit.obj.localId)
                                    }
                                }
                            }

                            OfflineBuildStudioPickAction.NONE -> Unit
                        }
                    },
                    boxSelectEnabled = state.boxSelectEnabled,
                    copySelectionEnabled = state.copySelectionEnabled,
                    selectedCount = state.selectedLocalIds.size,
                    onMarqueeSelect = { ids ->
                        runGuardedAction {
                            val applied = state.applyMarqueeSelection(ids)
                            if (applied.isEmpty()) {
                                setStatus(resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_marquee_none_found", "No eligible objects in selection box")), false)
                            }
                        }
                    },
                    onGroundTap = if (state.copySelectionEnabled && state.selectedLocalIds.isNotEmpty()) {
                        { groundPoint ->
                            val copied = backend.duplicateObjectsOnRay(
                                localIds = state.selectedLocalIds.toList(),
                                rayStart = cameraState.eyePosition(),
                                rayEnd = groundPoint,
                                surfaceNormal = Vec3(0f, 0f, 1f),
                                bypassRaycast = true,
                                rayEndIsIntersection = true,
                                copyCenters = state.copySelectionCenterCopy,
                                copyRotates = state.copySelectionRotateCopy,
                                onError = { setStatus(it, true) },
                            )
                            if (copied) {
                                setStatus(resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_status_copied_selection", "Copied selection onto surface")), false)
                                if (!state.copySelectionKeepTool) {
                                    state.toggleCopySelection(false)
                                }
                            }
                        }
                    } else {
                        null
                    },
                    marqueeCandidateFilter = { obj, eyePos ->
                        val settings = state.gridSettings
                        val movableOk = !settings.selectMovableOnly || !state.isPrimLocked(obj.localId)
                        val distOk = if (settings.limitSelectDistance) {
                            val pos = state.scene.worldTransform(obj)?.first ?: obj.position
                            val maxDist = BuildGridSettings.sanitizeMaxSelectDistance(settings.maxSelectDistanceMeters)
                            (pos - eyePos).length() <= maxDist
                        } else {
                            true
                        }
                        movableOk && distOk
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
                    editableMeshProvider = state::editableMeshFor,
                    assetResolver = studioAssetResolver,
                    lightingPreset = lightingPreset,
                    sceneGeometryVersion = state.sceneGeometryVersion,
                    sceneTransformVersion = state.sceneTransformVersion,
                    projectAssetsVersion = retainedAssetsVersion,
                    editedMeshRevision = state.editedMeshRevision,
                    lastEditedMeshLocalId = state.lastEditedMeshLocalId,
                    subObjectEditLocalId = state.subObjectEditLocalId,
                    subObjectEditMode = state.subObjectEditMode,
                    selectedSubObjectIds = state.selectedSubObjectIds,
                    onSubObjectPick = { elementId ->
                        if (elementId == null) {
                            state.clearSubObjectSelection()
                        } else {
                            state.selectSubObjectElement(elementId)
                        }
                    },
                    paused = arInspectorSubject != null,
                    forceFallback = force2DFallback,
                    onFallbackActivated = { force2DFallback = true },
                    requestedBackend = requestedBackend,
                    filamentApiPreference = filamentApiPreference,
                    renderSettings = renderSettings,
                    trimEventFlow = host?.buildStudioTrimEvent,
                    registerAsActiveEngine = registerAsActiveEngine,
                    unregisterAsActiveEngine = unregisterAsActiveEngine,
                    prepareHostEnginesForLaunch = prepareHostEnginesForLaunch,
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
                onToggleEditLinked = { enabled -> runGuardedAction { state.toggleEditLinked(enabled) } },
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
                    val fallbackTitle = ctx.getString(ViewerResourceBridge.stringResByName("offline_build_studio_title", "Offline Build Studio"))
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
        OfflineBuildStudioInspectorPane(
            modifier = paneModifier,
            ownVerticalScroll = ownVerticalScroll,
            inspectorScrollState = inspectorScrollState,
            state = state,
            hasUnsavedChanges = persistenceState.hasUnsavedChanges,
            showRecoverAction = controller != null && (
                persistenceState.showRecoveryBanner ||
                    persistenceState.recoveryStatus.hasRecoveryData
                ),
            backend = backend,
            prims = prims,
            propsMap = propsMap,
            selectedPrim = selectedPrim,
            selectedInspectInfo = selectedInspectInfo,
            posSizeDecimals = posSizeDecimals,
            rotDecimals = rotDecimals,
            objectEditGuard = objectEditGuard,
            promotedRoots = promotedRoots,
            anchorRootId = anchorRootId,
            undoRedoUi = undoRedoUi,
            assetDisplayNames = assetDisplayNames,
            offlineMaterialEnv = offlineMaterialEnv,
            swatchSession = swatchSession,
            snack = snack,
            outboxStore = outboxStore,
            normalizedAccountScope = normalizedAccountScope,
            hasSelectedAccount = hasSelectedAccount,
            isProjectBusy = isProjectBusy,
            isExportingCollada = fileLaunchers.isExportingCollada,
            activeTab = activeTab,
            onActiveTabChange = { activeTab = it },
            createPreset = createPreset,
            onCreatePresetChange = { createPreset = it },
            showWeightBreakdown = showWeightBreakdown,
            onShowWeightBreakdownChange = { showWeightBreakdown = it },
            showBudgetControls = showBudgetControls,
            onShowBudgetControlsChange = { showBudgetControls = it },
            customBudgetInput = customBudgetInput,
            onCustomBudgetInputChange = { customBudgetInput = it },
            statusBanner = statusBanner,
            onStatusBannerChange = { statusBanner = it },
            copiedFace = copiedFace,
            onCopiedFaceChange = { copiedFace = it },
            copiedShape = copiedShape,
            onCopiedShapeChange = { copiedShape = it },
            activeTransformClipboard = activeTransformClipboard,
            onTransformClipboardChange = updateTransformClipboard,
            defaultCreationPermissions = activeDefaultCreationPermissions,
            onUpdateDefaultCreationPermissions = updateDefaultCreationPermissions,
            onFocusCamera = { center, radius ->
                cameraState = cameraState.focusOn(center, radius)
            },
            onShowLinearArray = { runGuardedAction { showLinearArray = true } },
            onShowColladaExportDialog = { runGuardedAction { showColladaExportDialog = true } },
            openQueueOutboxDialog = openQueueOutboxDialog,
            onRequestOpenPfs = { hasOverwriteRisk ->
                runGuardedAction {
                    if (hasOverwriteRisk) {
                        pendingPfsOverwriteAction = PendingPfsOverwriteAction.OPEN
                    } else {
                        fileLaunchers.launchOpenPfsPicker()
                    }
                }
            },
            onRequestSavePfs = { runGuardedAction { fileLaunchers.launchSavePfsPicker() } },
            onRequestRecoverPfs = { hasOverwriteRisk ->
                runGuardedAction {
                    if (hasOverwriteRisk) {
                        pendingPfsOverwriteAction = PendingPfsOverwriteAction.RECOVER
                    } else {
                        fileLaunchers.launchRecoverPfs(false)
                    }
                }
            },
            onOpenAssetPicker = openOfflineAssetPicker,
            onStartFaceDropper = { faceDropperActive = true },
            onUpdateArrayGhostPreview = { arrayGhostPreview = it },
            onEditScript = { prim, item ->
                editingOfflineScriptTarget = OfflineTaskContentTarget(
                    localId = prim.localId,
                    itemId = item.itemId,
                )
            },
            onViewNotecard = { prim, item ->
                viewingOfflineNotecardTarget = OfflineTaskContentTarget(
                    localId = prim.localId,
                    itemId = item.itemId,
                )
            },
            resolveSubObjectMeshForPrim = { obj ->
                val sculpt = obj.sculpt
                if (sculpt != null && sculpt.kind == SculptKind.MESH) {
                    val assetId = sculpt.assetId
                    val rawBytes = exportMeshBytesProvider(assetId)
                    val decoded = rawBytes?.takeIf { it.isNotEmpty() }?.let { bytes ->
                        runCatching { LlMesh.decode(asset = bytes, preferred = "high_lod") }.getOrNull()
                    }
                    if (decoded != null && decoded.faces.isNotEmpty()) {
                        val isRigged = EditableStudioMesh.isRigged(decoded)
                        (if (isRigged) null else PrimMesh(decoded.faces)) to isRigged
                    } else {
                        null to false
                    }
                } else {
                    null to false
                }
            },
        )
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
        shouldUseOfflineBuildStudioCompactScroll(
            structuralHeightDp = structuralHeightDp,
            fontScale = app.linkpoint.viewer.theme.currentEffectiveFontScale(),
        )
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

    OfflineAssetPickerSheetHost(
        request = activeAssetPicker,
        textureStore = effectiveLocalAssetStore,
        unsupportedAssetTypeMessage = unsupportedOfflineAssetPickerMsg,
        dependencies = offlineMaterialEnv.localTexturePickerDependencies,
        primExists = { state.scene.get(it) != null },
        onApplyPickedAsset = { pickerReq, entry ->
            applyOfflineAssetPickerSelection(
                state = state,
                backend = backend,
                request = pickerReq,
                assetId = entry.id,
                scope = scope,
                peekBaseMaterial = studioAssetResolver::peekBaseMaterial,
                onSceneVersionChanged = { state.notifySceneVersionChanged() },
                onError = { setStatus(it, true) },
            )
        },
        onSceneVersionChanged = { state.notifySceneVersionChanged() },
        onError = { setStatus(it, true) },
        onDismiss = { activeAssetPicker = null },
    )

    OfflineBuildStudioContentEditorsHost(
        state = state,
        backend = backend,
        editingScriptTarget = editingOfflineScriptTarget,
        viewingNotecardTarget = viewingOfflineNotecardTarget,
        editingNotecardTarget = editingOfflineNotecardTarget,
        onDismissScriptEditor = { editingOfflineScriptTarget = null },
        onDismissNotecardReader = { viewingOfflineNotecardTarget = null },
        onOpenNotecardEditor = { target -> editingOfflineNotecardTarget = target },
        onDismissNotecardEditor = { editingOfflineNotecardTarget = null },
        onStatus = setStatus,
    )
}

internal enum class OfflineBuildStudioPickAction {
    SAMPLE_FACE_SWATCH,
    COPY_SELECTION_TO_SURFACE,
    PIN_MEASURE_POINT,
    CLEAR_SELECTION,
    SELECT_PRIM,
    NONE,
}

internal fun resolveOfflineBuildStudioPickAction(
    faceDropperActive: Boolean,
    copySelectionEnabled: Boolean,
    gizmoMode: GizmoMode,
    hasSelection: Boolean,
    hasHit: Boolean,
): OfflineBuildStudioPickAction = when {
    faceDropperActive -> if (hasHit) OfflineBuildStudioPickAction.SAMPLE_FACE_SWATCH else OfflineBuildStudioPickAction.NONE
    copySelectionEnabled && hasSelection -> if (hasHit) OfflineBuildStudioPickAction.COPY_SELECTION_TO_SURFACE else OfflineBuildStudioPickAction.NONE
    gizmoMode == GizmoMode.MEASURE -> if (hasHit) OfflineBuildStudioPickAction.PIN_MEASURE_POINT else OfflineBuildStudioPickAction.NONE
    !hasHit -> if (hasSelection) OfflineBuildStudioPickAction.CLEAR_SELECTION else OfflineBuildStudioPickAction.NONE
    else -> OfflineBuildStudioPickAction.SELECT_PRIM
}
