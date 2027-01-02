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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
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
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.EditableStudioMesh
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.PrimMesh
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.StudioBuildSyncManifestStore
import app.linkpoint.core.scene.StudioPlanPreflightBlocker
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.evaluateStructuralLinksetBlockers
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PfsBundledAsset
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
import app.linkpoint.viewer.ui.components.HingeSafeModalFrame
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.world.ArSpatialSubjectAdapter
import app.linkpoint.viewer.world.BuildStudioAsyncAssetResolver
import app.linkpoint.viewer.world.BuildStudioCameraState
import app.linkpoint.viewer.world.BuildStudioPreFlightDecision
import app.linkpoint.viewer.world.BuildStudioViewportRenderer
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.OfflineBuildStudioSession
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.RenderMemoryTrimmable
import app.linkpoint.viewer.world.StudioRenderSettings
import app.linkpoint.viewer.world.shared.GizmoCoordFrame
import app.linkpoint.viewer.world.shared.GizmoMode
import app.linkpoint.viewer.world.shared.MeasurePinId
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import app.linkpoint.viewer.world.shared.ViewportGizmoKind
import app.linkpoint.viewer.world.shared.ViewportGizmoProjector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR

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
    manifestStore: StudioBuildSyncManifestStore? = host?.studioBuildSyncManifestStore,
    preFlightEvaluator: ((Context, RenderEngineBackend, FilamentGraphicsApi) -> BuildStudioPreFlightDecision)? = null,
    rendererFactory: ((Context, BuildStudioPreFlightDecision) -> BuildStudioViewportRenderer)? = null,
    localAssetStore: StudioLocalAssetStore? = null,
    offlineBaseMaterialLookup: (suspend (UUID) -> GltfMaterial?)? = null,
    colladaAvailableSpaceBytesProvider: ((File) -> Long)? = null,
    outboxStagingFreeSpaceBytesProvider: ((File) -> Long)? = null,
    outboxTierDefaults: DeviceTierDefaults? = null,
    onRequestExit: (() -> Unit)? = null,
) {
    val uiDensity = LocalDensity.current.density
    val ctx = LocalContext.current
    val resources = ctx.resources
    val hostSnack = LocalSnackbarHostState.current
    val fallbackSnack = remember { SnackbarHostState() }
    val snack = hostSnack ?: fallbackSnack
    val scope = rememberCoroutineScope()
    val tierDefaults = remember(ctx) { LocalGridRuntime.resolveDeviceTierDefaults(ctx) }
    val screenState = rememberOfflineBuildStudioScreenState(
        state = state,
        accountScope = accountScope,
        gridKey = gridKey,
    )
    DisposableEffect(screenState.sectionState) {
        onDispose { screenState.sectionState.reset() }
    }
    val persistenceState = rememberOfflineBuildStudioPersistenceState(
        controller = controller,
        state = state,
        screenState = screenState,
    )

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
    val controllerRetainedAssetsVersion by if (controller != null) {
        controller.retainedAssetsVersion.collectAsStateWithLifecycle()
    } else {
        remember { mutableIntStateOf(0) }
    }
    val retainedAssetsVersion = controllerRetainedAssetsVersion + screenState.fallbackRetainedAssetsVersion
    val currentFallbackPbrMaterials by rememberUpdatedState(screenState.fallbackRetainedPbrMaterials)
    val currentFallbackBundledAssets by rememberUpdatedState(screenState.fallbackRetainedBundledAssets)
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
    val studioAssetResolver = rememberStudioAssetResolver(
        controller = controller,
        host = host,
        gridKey = gridKey,
        memoryBudgetProfile = memoryBudgetProfile,
        projectBaseMaterialProvider = projectBaseMaterialProvider,
        projectMeshBytesProvider = projectMeshBytesProvider,
        projectSculptBytesProvider = projectSculptBytesProvider,
        deviceTierProvider = { currentDeviceTier },
    )

    val exportMeshBytesProvider: (UUID) -> ByteArray? = remember(host, gridKey, projectMeshBytesProvider) {
        val cache = host?.caches
        val effectiveGrid = GridCacheKey.sanitize(gridKey)
        val provider: (UUID) -> ByteArray? = { assetId: UUID ->
            projectMeshBytesProvider(assetId)
                ?: cache?.readCachedBytesForGrid(effectiveGrid, CacheBucket.MESHES_ASSETS, "mesh_$assetId")
        }
        provider
    }
    val exportSculptBytesProvider: (UUID) -> ByteArray? = remember(host, gridKey, projectSculptBytesProvider) {
        val cache = host?.caches
        val effectiveGrid = GridCacheKey.sanitize(gridKey)
        val provider: (UUID) -> ByteArray? = { assetId: UUID ->
            projectSculptBytesProvider(assetId)
                ?: cache?.readCachedBytesForGrid(effectiveGrid, CacheBucket.TEXTURES, "tex_$assetId")
        }
        provider
    }
    val exportBaseMaterialProvider: (UUID) -> GltfMaterial? = remember(host, gridKey, studioAssetResolver) {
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

    val configuration = LocalConfiguration.current
    val backend = remember(state, resources, configuration) {
        OfflineSceneBuildBackend(
            state = state,
            formatError = { error -> formatOfflineBuildError(resources, error) },
        )
    }
    val activeTransformClipboard = if (host != null) {
        host.buildTransformClipboard.collectAsStateWithLifecycle().value
    } else {
        screenState.copiedTransform
    }
    val updateTransformClipboard: (BuildTransformClipboard) -> Unit = { next ->
        if (host != null) {
            host.buildTransformClipboard.value = next
        } else {
            screenState.copiedTransform = next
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
            screenState.fallbackRetainedPbrMaterials = restoredPbrMaterials
            screenState.fallbackRetainedBundledAssets = restoredBundledAssets
            screenState.fallbackRetainedAssetsVersion++
        },
        resolvedOfflineBaseMaterialLookup = resolvedOfflineBaseMaterialLookup,
        onStatusBannerChange = { screenState.statusBanner = it },
        onExternalPfsImported = { screenState.importedFromExternalPfs = true },
        onProjectRecovered = { screenState.resetExternalImportState() },
    )
    val isProjectBusy = fileLaunchers.pfsWorking || persistenceState.isWorking || screenState.isQueueingToOutbox

    val openOfflineAssetPicker: (Int, String, Long, Int, OfflineAssetPickerSlot) -> Unit =
        { assetType, title, primLocalId, faceIndex, slot ->
            if (isOfflineAssetPickerSupported(assetType)) {
                screenState.activeAssetPicker = OfflineAssetPickerRequest(
                    assetType = assetType,
                    title = title,
                    primLocalId = primLocalId,
                    faceIndex = faceIndex,
                    slot = slot,
                )
            } else {
                screenState.activeAssetPicker = null
                screenState.setStatus(unsupportedOfflineAssetPickerMsg, true)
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
    val rotDecimals = if (posSizeDecimals == BuildGridSettings.DEFAULT_DECIMAL_PRECISION) 1 else posSizeDecimals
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
        state.referenceLocalId,
        state.gridSettings,
        state.editLinkedEnabled,
        state.multiSelectEnabled,
        isGizmoLocked,
        screenState.gizmoMode,
        uiDensity,
        screenState.measurePointA,
        screenState.measurePointB,
        screenState.measureShowAvatarSilhouette,
        screenState.measureAvatarHeightMeters,
        state.subObjectEditLocalId,
        state.subObjectEditMode,
        state.selectedSubObjectIds,
        state.editedMeshRevision,
        screenState.soundRadiusPreviewOverride,
    ) {
        val subObjectActive = state.isSubObjectEditActive
        val resolvedReferenceLocalId = state.referenceLocalId?.takeIf { it in state.selectedLocalIds }
            ?: state.selectedLocalIds.lastOrNull()
        ViewportGizmoConfig(
            kind = ViewportGizmoKind.BUILD_STUDIO,
            mode = screenState.gizmoMode,
            coordFrame = GizmoCoordFrame.fromBuildCoordinateFrame(state.gridSettings.frame),
            snapEnabled = state.gridSettings.snapEnabled,
            gridSnapMeters = state.gridSettings.effectiveLinearStepMeters,
            angleSnapDegrees = state.gridSettings.rotationStepDegrees,
            scaleSnapMeters = state.gridSettings.effectiveLinearStepMeters,
            isObjectLocked = isGizmoLocked,
            buildEditLinkedMode = state.editLinkedEnabled,
            buildMultiSelectMode = state.multiSelectEnabled,
            selectedLocalIds = state.selectedLocalIds,
            density = uiDensity,
            measurePointA = screenState.measurePointA,
            measurePointB = screenState.measurePointB,
            measureShowAvatarSilhouette = screenState.measureShowAvatarSilhouette,
            measureAvatarHeightMeters = screenState.measureAvatarHeightMeters,
            subObjectMode = subObjectActive,
            subObjectLocalId = if (subObjectActive) state.subObjectEditLocalId else null,
            subObjectPivotWorld = if (subObjectActive) state.activeSubObjectCentroidWorld() else null,
            showLightRadius = state.gridSettings.showLightRadius,
            showSoundRadius = state.gridSettings.showSoundRadius,
            soundRadiusPreviewOverride = screenState.soundRadiusPreviewOverride,
            showHiddenSelection = state.gridSettings.showHiddenSelection,
            referenceObjectLocalId = resolvedReferenceLocalId,
            editAxisAtRoot = state.gridSettings.editAxisAtRoot,
        )
    }

    val gizmoCallbacks = remember(state, screenState) {
        ViewportGizmoCallbacks(
            onBuildTransformApply = transform@{ updates, isFinal, beforePositions ->
                if (screenState.gizmoMode == GizmoMode.MEASURE) return@transform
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
                    MeasurePinId.POINT_A -> screenState.measurePointA = worldPoint
                    MeasurePinId.POINT_B -> screenState.measurePointB = worldPoint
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
                screenState.statusBanner = BuildStudioStatus(
                    message = ctx.getString(ViewerResourceBridge.stringResByName("offline_build_outbox_no_account_notice", "Select a saved account in Offline Companion Hub before queueing builds to the Outbox.")),
                    isError = true,
                )
            }

            prims.isEmpty() -> {
                screenState.statusBanner = BuildStudioStatus(
                    message = ctx.getString(ViewerResourceBridge.stringResByName("offline_build_outbox_error_empty_scene", "Add at least one prim before queueing to the Offline Outbox.")),
                    isError = true,
                )
            }

            else -> {
                runGuardedAction {
                    screenState.statusBanner = null
                    screenState.pendingOutboxProject = null
                    screenState.showOutboxQueueDialog = true
                }
            }
        }
    }

    OfflineBuildStudioDialogs(
        screenState = screenState,
        controller = controller,
        state = state,
        host = host,
        gridKey = gridKey,
        prims = prims,
        deviceTier = deviceTier,
        currentDeviceTierProvider = { currentDeviceTier },
        memoryBudgetProfile = memoryBudgetProfile,
        filamentApiPreference = filamentApiPreference,
        tierDefaults = tierDefaults,
        outboxTierDefaults = outboxTierDefaults,
        outboxStore = outboxStore,
        manifestStore = manifestStore,
        normalizedAccountScope = normalizedAccountScope,
        effectiveLocalAssetStore = effectiveLocalAssetStore,
        effectiveTextureStore = effectiveTextureStore,
        studioAssetResolver = studioAssetResolver,
        exportMeshBytesProvider = exportMeshBytesProvider,
        exportSculptBytesProvider = exportSculptBytesProvider,
        exportBaseMaterialProvider = exportBaseMaterialProvider,
        resolvedOfflineBaseMaterialLookup = resolvedOfflineBaseMaterialLookup,
        currentFallbackPbrMaterialsProvider = { currentFallbackPbrMaterials },
        currentFallbackBundledAssetsProvider = { currentFallbackBundledAssets },
        colladaAvailableSpaceBytesProvider = colladaAvailableSpaceBytesProvider,
        outboxStagingFreeSpaceBytesProvider = outboxStagingFreeSpaceBytesProvider,
        fileLaunchers = fileLaunchers,
        objectEditGuard = objectEditGuard,
        scope = scope,
    )

    val viewportContentDescription = stringResource(BuildStudioR.string.offline_build_studio_viewport_cd)
    val inspectorScrollState = rememberScrollState()

    val viewportPane: @Composable (Modifier, Boolean) -> Unit = { paneModifier, fillViewportHeight ->
        OfflineBuildStudioViewportPane(
            modifier = paneModifier,
            fillViewportHeight = fillViewportHeight,
            screenState = screenState,
            state = state,
            host = host,
            gridKey = gridKey,
            backend = backend,
            studioSession = studioSession,
            studioAssetResolver = studioAssetResolver,
            swatchSession = swatchSession,
            effectiveLocalAssetStore = effectiveLocalAssetStore,
            projectBaseMaterialProvider = projectBaseMaterialProvider,
            projectMeshBytesProvider = projectMeshBytesProvider,
            projectSculptBytesProvider = projectSculptBytesProvider,
            deviceTier = deviceTier,
            memoryBudgetProfile = memoryBudgetProfile,
            requestedBackend = requestedBackend,
            filamentApiPreference = filamentApiPreference,
            renderSettings = renderSettings,
            retainedAssetsVersion = retainedAssetsVersion,
            gizmoConfig = gizmoConfig,
            gizmoCallbacks = gizmoCallbacks,
            prims = prims,
            selectedPrim = selectedPrim,
            advisoryLandImpact = advisoryEstimate.landImpact,
            viewportContentDescription = viewportContentDescription,
            runGuardedAction = runGuardedAction,
            registerAsActiveEngine = registerAsActiveEngine,
            unregisterAsActiveEngine = unregisterAsActiveEngine,
            prepareHostEnginesForLaunch = prepareHostEnginesForLaunch,
            preFlightEvaluator = preFlightEvaluator,
            rendererFactory = rendererFactory,
        )
    }

    val inspectorPane: @Composable (Modifier, Boolean) -> Unit = { paneModifier, ownVerticalScroll ->
        OfflineBuildStudioInspectorPane(
            modifier = paneModifier,
            ownVerticalScroll = ownVerticalScroll,
            inspectorScrollState = inspectorScrollState,
            state = state,
            hasUnsavedChanges = persistenceState.hasUnsavedChanges,
            showRecoverAction = controller != null && (persistenceState.showRecoveryBanner || persistenceState.recoveryStatus.hasRecoveryData),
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
            activeTab = screenState.activeTab,
            onActiveTabChange = { screenState.activeTab = it },
            sectionState = screenState.sectionState,
            createPreset = screenState.createPreset,
            onCreatePresetChange = { screenState.createPreset = it },
            showWeightBreakdown = screenState.showWeightBreakdown,
            onShowWeightBreakdownChange = { screenState.showWeightBreakdown = it },
            showBudgetControls = screenState.showBudgetControls,
            onShowBudgetControlsChange = { screenState.showBudgetControls = it },
            customBudgetInput = screenState.customBudgetInput,
            onCustomBudgetInputChange = { screenState.customBudgetInput = it },
            statusBanner = screenState.statusBanner,
            onStatusBannerChange = { screenState.statusBanner = it },
            copiedFace = screenState.copiedFace,
            onCopiedFaceChange = { screenState.copiedFace = it },
            copiedShape = screenState.copiedShape,
            onCopiedShapeChange = { screenState.copiedShape = it },
            activeTransformClipboard = activeTransformClipboard,
            onTransformClipboardChange = updateTransformClipboard,
            defaultCreationPermissions = activeDefaultCreationPermissions,
            onUpdateDefaultCreationPermissions = updateDefaultCreationPermissions,
            onFocusCamera = { center, radius ->
                screenState.cameraState = screenState.cameraState.focusOn(center, radius)
            },
            onShowLinearArray = { runGuardedAction { screenState.showLinearArray = true } },
            onShowColladaExportDialog = { runGuardedAction { screenState.showColladaExportDialog = true } },
            openQueueOutboxDialog = openQueueOutboxDialog,
            onOpenFloorplanEditor = { runGuardedAction { screenState.showFloorplanEditor = true } },
            onRequestOpenPfs = { hasOverwriteRisk ->
                runGuardedAction {
                    if (hasOverwriteRisk) {
                        screenState.pendingPfsOverwriteAction = PendingPfsOverwriteAction.OPEN
                    } else {
                        fileLaunchers.launchOpenPfsPicker()
                    }
                }
            },
            onRequestSavePfs = { runGuardedAction { fileLaunchers.launchSavePfsPicker() } },
            onRequestRecoverPfs = { hasOverwriteRisk ->
                runGuardedAction {
                    if (hasOverwriteRisk) {
                        screenState.pendingPfsOverwriteAction = PendingPfsOverwriteAction.RECOVER
                    } else {
                        fileLaunchers.launchRecoverPfs(false)
                    }
                }
            },
            onOpenAssetPicker = openOfflineAssetPicker,
            onStartFaceDropper = { screenState.faceDropperActive = true },
            onUpdateArrayGhostPreview = { screenState.arrayGhostPreview = it },
            onUpdateSitTargetGhostPreview = { screenState.sitTargetGhostPreview = it },
            onUpdateParticlePreview = { screenState.particlePreviewOverride = it },
            onUpdateSoundRadiusPreview = { screenState.soundRadiusPreviewOverride = it },
            onEditScript = { prim, item -> screenState.editingOfflineScriptTarget = OfflineTaskContentTarget(prim.localId, item.itemId) },
            onViewNotecard = { prim, item -> screenState.viewingOfflineNotecardTarget = OfflineTaskContentTarget(prim.localId, item.itemId) },
            resolveSubObjectMeshForPrim = { obj -> resolveOfflineSubObjectMesh(obj, exportMeshBytesProvider) },
        )
    }

    OfflineBuildStudioLayoutScaffold(
        modifier = modifier,
        inspectorScrollState = inspectorScrollState,
        viewportPane = viewportPane,
        inspectorPane = inspectorPane,
        hostSnack = hostSnack,
        fallbackSnack = fallbackSnack,
    )

    OfflineAssetPickerSheetHost(
        request = screenState.activeAssetPicker,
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
                onError = { screenState.setStatus(it, true) },
            )
        },
        onSceneVersionChanged = { state.notifySceneVersionChanged() },
        onError = { screenState.setStatus(it, true) },
        onDismiss = { screenState.activeAssetPicker = null },
    )

    OfflineBuildStudioContentEditorsHost(
        state = state,
        backend = backend,
        editingScriptTarget = screenState.editingOfflineScriptTarget,
        viewingNotecardTarget = screenState.viewingOfflineNotecardTarget,
        editingNotecardTarget = screenState.editingOfflineNotecardTarget,
        onDismissScriptEditor = { screenState.editingOfflineScriptTarget = null },
        onDismissNotecardReader = { screenState.viewingOfflineNotecardTarget = null },
        onOpenNotecardEditor = { target -> screenState.editingOfflineNotecardTarget = target },
        onDismissNotecardEditor = { screenState.editingOfflineNotecardTarget = null },
        onStatus = screenState::setStatus,
    )
}

@Composable
private fun rememberOfflineBuildStudioPersistenceState(
    controller: OfflineBuildStudioController?,
    state: OfflineBuildStudioState,
    screenState: OfflineBuildStudioScreenState,
): OfflineBuildStudioPersistenceState {
    val persistenceState by if (controller != null) {
        controller.persistenceState.collectAsStateWithLifecycle()
    } else {
        remember { mutableStateOf(OfflineBuildStudioPersistenceState(isInitialized = true)) }
    }
    LaunchedEffect(controller) { controller?.ensureLoaded() }
    DisposableEffect(controller) {
        onDispose {
            controller?.flushPendingAutosave()
        }
    }
    LaunchedEffect(controller, persistenceState.isExternallyImportedProject) {
        if (controller != null) {
            screenState.importedFromExternalPfs = persistenceState.isExternallyImportedProject
        }
    }
    DisposableEffect(controller, state) {
        if (controller == null) {
            state.setOnSceneReplacedListener {
                screenState.resetExternalImportState()
            }
        }
        onDispose {
            if (controller == null) {
                state.setOnSceneReplacedListener(null)
            }
        }
    }
    return persistenceState
}

@Composable
private fun OfflineBuildStudioDialogs(
    screenState: OfflineBuildStudioScreenState,
    controller: OfflineBuildStudioController?,
    state: OfflineBuildStudioState,
    host: ViewerHost?,
    gridKey: String,
    prims: List<SimObject>,
    deviceTier: DeviceTier,
    currentDeviceTierProvider: () -> DeviceTier,
    memoryBudgetProfile: MemoryBudgetProfile,
    filamentApiPreference: FilamentGraphicsApi,
    tierDefaults: DeviceTierDefaults,
    outboxTierDefaults: DeviceTierDefaults?,
    outboxStore: OfflineOutboxStore?,
    manifestStore: StudioBuildSyncManifestStore?,
    normalizedAccountScope: String?,
    effectiveLocalAssetStore: StudioLocalAssetStore,
    effectiveTextureStore: LocalTextureStore,
    studioAssetResolver: BuildStudioAsyncAssetResolver,
    exportMeshBytesProvider: (UUID) -> ByteArray?,
    exportSculptBytesProvider: (UUID) -> ByteArray?,
    exportBaseMaterialProvider: (UUID) -> GltfMaterial?,
    resolvedOfflineBaseMaterialLookup: suspend (UUID) -> GltfMaterial?,
    currentFallbackPbrMaterialsProvider: () -> Map<UUID, GltfMaterial>,
    currentFallbackBundledAssetsProvider: () -> Map<UUID, PfsBundledAsset>,
    colladaAvailableSpaceBytesProvider: ((File) -> Long)?,
    outboxStagingFreeSpaceBytesProvider: ((File) -> Long)?,
    fileLaunchers: OfflineBuildStudioFileLaunchers,
    objectEditGuard: OfflineBuildStudioObjectEditGuard,
    scope: CoroutineScope,
) {
    val ctx = LocalContext.current
    val resources = ctx.resources

    OfflineBuildStudioFloorplanOutboxDialogs(
        screenState = screenState,
        controller = controller,
        state = state,
        host = host,
        prims = prims,
        tierDefaults = tierDefaults,
        outboxTierDefaults = outboxTierDefaults,
        outboxStore = outboxStore,
        manifestStore = manifestStore,
        normalizedAccountScope = normalizedAccountScope,
        effectiveTextureStore = effectiveTextureStore,
        resolvedOfflineBaseMaterialLookup = resolvedOfflineBaseMaterialLookup,
        currentFallbackPbrMaterialsProvider = currentFallbackPbrMaterialsProvider,
        currentFallbackBundledAssetsProvider = currentFallbackBundledAssetsProvider,
        outboxStagingFreeSpaceBytesProvider = outboxStagingFreeSpaceBytesProvider,
        scope = scope,
    )

    if (screenState.showLinearArray) {
        OfflineLinearArrayDialog(state, onDismiss = { screenState.showLinearArray = false })
    }

    if (objectEditGuard.pendingDiscardAction != null) {
        OfflineBuildStudioDiscardEditsDialog(
            onConfirm = objectEditGuard.confirmDiscard,
            onDismiss = objectEditGuard.dismissDiscard,
        )
    }

    val activeOverwriteAction = screenState.pendingPfsOverwriteAction
    if (activeOverwriteAction != null) {
        val isRecover = activeOverwriteAction == PendingPfsOverwriteAction.RECOVER
        ThemedDialog(
            title = stringResource(
                if (isRecover) {
                    BuildStudioR.string.offline_grid_pfs_overwrite_recover_title
                } else {
                    BuildStudioR.string.offline_grid_pfs_overwrite_open_title
                },
            ),
            onDismissRequest = { screenState.pendingPfsOverwriteAction = null },
            dismissButton = {
                ThemedButton(
                    onClick = { screenState.pendingPfsOverwriteAction = null },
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
                        screenState.pendingPfsOverwriteAction = null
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
                                BuildStudioR.string.offline_grid_pfs_overwrite_confirm_recover
                            } else {
                                BuildStudioR.string.offline_grid_pfs_overwrite_confirm_open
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
                        BuildStudioR.string.offline_grid_pfs_overwrite_recover_message
                    } else {
                        BuildStudioR.string.offline_grid_pfs_overwrite_open_message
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

    if (screenState.showColladaExportDialog) {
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
            onDismiss = { screenState.showColladaExportDialog = false },
            onConfirmExport = { targetPrims, format, policy ->
                screenState.showColladaExportDialog = false
                fileLaunchers.clearStagedExport(true)
                fileLaunchers.setExportingCollada(true)
                screenState.statusBanner = null
                val _ = scope.launch {
                    val activeStreamingTier = AssetStreamingTier.fromDeviceTier(currentDeviceTierProvider())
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
                                allScenePrims = prims,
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
                            screenState.statusBanner = BuildStudioStatus(
                                message = formatOfflineColladaExportError(resources, err),
                                isError = true,
                            )
                        },
                    )
                }
            },
        )
    }

    screenState.arInspectorSubject?.let { subject ->
        FeatureBuildStudioHostBridge.modals.ArSpatialInspector(
            subject = subject,
            onDismiss = { screenState.arInspectorSubject = null },
            host = host,
            deviceTier = deviceTier,
            memoryBudgetProfile = memoryBudgetProfile,
            gridKey = gridKey,
            filamentApiPreference = filamentApiPreference,
        )
    }
}

@Composable
internal fun OfflineBuildStudioFloorplanOutboxDialogs(
    screenState: OfflineBuildStudioScreenState,
    controller: OfflineBuildStudioController?,
    state: OfflineBuildStudioState,
    host: ViewerHost?,
    prims: List<SimObject>,
    tierDefaults: DeviceTierDefaults,
    outboxTierDefaults: DeviceTierDefaults?,
    outboxStore: OfflineOutboxStore?,
    manifestStore: StudioBuildSyncManifestStore? = host?.studioBuildSyncManifestStore,
    normalizedAccountScope: String?,
    effectiveTextureStore: LocalTextureStore,
    resolvedOfflineBaseMaterialLookup: suspend (UUID) -> GltfMaterial?,
    currentFallbackPbrMaterialsProvider: () -> Map<UUID, GltfMaterial>,
    currentFallbackBundledAssetsProvider: () -> Map<UUID, PfsBundledAsset>,
    outboxStagingFreeSpaceBytesProvider: ((File) -> Long)?,
    scope: CoroutineScope,
) {
    val ctx = LocalContext.current
    val resources = ctx.resources

    if (screenState.showFloorplanEditor) {
        FloorplanEditorDialog(
            mode = FloorplanEditorMode.OFFLINE,
            gridSettings = state.gridSettings,
            onDismiss = { screenState.showFloorplanEditor = false },
            onStatus = screenState::setStatus,
            targetParcelBudget = state.targetParcelBudget,
            onInsertOfflineProject = { compiledProject ->
                val result = state.insertPrimforgeProject(
                    project = compiledProject,
                    label = "Insert ${compiledProject.manifest.projectName}",
                )
                if (result.isSuccess) {
                    val (center, radius) = state.computeFocusTargetAndRadius(useSelectionOnly = true)
                    screenState.cameraState = screenState.cameraState.focusOn(center, radius)
                    screenState.setStatus(
                        "Inserted ${result.insertedLocalIds.size} floorplan prims into offline scene.",
                        false,
                    )
                    screenState.showFloorplanEditor = false
                } else {
                    screenState.setStatus(
                        result.errorMessage ?: "Failed to insert floorplan.",
                        true,
                    )
                }
            },
            onQueueOfflineProject = if (normalizedAccountScope != null && outboxStore != null) {
                { compiledProject ->
                    screenState.pendingOutboxProject = compiledProject
                    screenState.showFloorplanEditor = false
                    screenState.showOutboxQueueDialog = true
                }
            } else {
                null
            },
        )
    }

    if (screenState.showOutboxQueueDialog) {
        val pendingProject = screenState.pendingOutboxProject
        val initialProjectName = pendingProject?.manifest?.projectName?.takeIf { it.isNotBlank() }
            ?: controller?.currentProjectName()
            ?: OfflineBuildStudioController.DEFAULT_PROJECT_NAME
        val outboxPrimCount = pendingProject?.prims?.size ?: prims.size
        val structuralBlockers = remember(pendingProject, prims) {
            evaluateStructuralLinksetBlockers(pendingProject?.prims ?: state.buildLocalScenePrims())
        }
        OfflineStudioOutboxQueueDialog(
            initialProjectName = initialProjectName,
            primCount = outboxPrimCount,
            isQueueing = screenState.isQueueingToOutbox,
            structuralBlockers = structuralBlockers,
            onDismiss = {
                screenState.showOutboxQueueDialog = false
                screenState.pendingOutboxProject = null
            },
            onConfirm = { request ->
                val projectToQueue = screenState.pendingOutboxProject
                screenState.showOutboxQueueDialog = false
                screenState.pendingOutboxProject = null
                val scopeKey = normalizedAccountScope
                val store = outboxStore
                if (scopeKey == null || store == null) {
                    screenState.statusBanner = BuildStudioStatus(
                        message = ctx.getString(ViewerResourceBridge.stringResByName("offline_build_outbox_no_account_notice", "Select a saved account in Offline Companion Hub before queueing builds to the Outbox.")),
                        isError = true,
                    )
                } else {
                    screenState.isQueueingToOutbox = true
                    screenState.statusBanner = null
                    val _ = scope.launch {
                        try {
                            val project = withContext(Dispatchers.IO) {
                                if (projectToQueue != null) {
                                    projectToQueue.copy(
                                        manifest = projectToQueue.manifest.copy(
                                            projectName = request.projectName,
                                        ),
                                        regionName = request.projectName,
                                    )
                                } else if (controller != null) {
                                    controller.snapshotProject(request.projectName)
                                } else {
                                    buildFallbackPrimforgeProject(
                                        projectName = request.projectName,
                                        state = state,
                                        textureStore = effectiveTextureStore,
                                        retainedPbrMaterials = currentFallbackPbrMaterialsProvider(),
                                        retainedBundledAssets = currentFallbackBundledAssetsProvider(),
                                        baseMaterialLookup = resolvedOfflineBaseMaterialLookup,
                                    )
                                }
                            }
                            if (project.prims.isEmpty()) {
                                screenState.statusBanner = BuildStudioStatus(
                                    message = ctx.getString(ViewerResourceBridge.stringResByName("offline_build_outbox_error_empty_scene", "Add at least one prim before queueing to the Offline Outbox.")),
                                    isError = true,
                                )
                                return@launch
                            }
                            val postSnapshotBlockers = evaluateStructuralLinksetBlockers(project.prims)
                            if (postSnapshotBlockers.isNotEmpty()) {
                                val blockerMessage = when (val first = postSnapshotBlockers.first()) {
                                    is StudioPlanPreflightBlocker.LinksetLimitExceeded -> ctx.getString(
                                        BuildStudioR.string.world_build_rez_studio_plan_blocker_linkset_limit,
                                        first.primCount,
                                        first.maxPrims,
                                    )

                                    is StudioPlanPreflightBlocker.LinksetDistanceExceeded -> ViewerResourceBridge.getStringByName(
                                        context = ctx,
                                        name = "world_build_rez_studio_plan_blocker_linkset_distance",
                                        fallbackText = "Linkset span (%1\$.1f m) exceeds the maximum allowed (%2\$.0f m).",
                                        first.maxDistanceMeters,
                                        first.maxAllowedMeters,
                                    )

                                    else -> ctx.getString(BuildStudioR.string.world_build_rez_studio_plan_queue_stage_failed)
                                }
                                screenState.statusBanner = BuildStudioStatus(
                                    message = blockerMessage,
                                    isError = true,
                                )
                                return@launch
                            }
                            val resolvedOutboxTierDefaults = outboxTierDefaults
                                ?: host?.prefs?.deviceTierDefaults
                                ?: tierDefaults
                            val freeSpaceProvider: (File) -> Long = outboxStagingFreeSpaceBytesProvider
                                ?: { dir -> allocatableSpaceBytesForStaging(ctx, dir) }
                            val isExternalImport = projectToQueue == null &&
                                ((controller?.isExternallyImportedProject() == true) || screenState.importedFromExternalPfs)
                            val enqueueResult = withContext(Dispatchers.IO) {
                                val resolvedProvenanceToken = resolveOfflineLocalManifestProvenanceToken(
                                    manifestStore = manifestStore,
                                    accountScope = scopeKey,
                                    projectId = project.manifest.projectId,
                                    targetRegionName = request.targetRegionName,
                                    isExternalImport = isExternalImport,
                                )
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
                                    manifestProvenanceToken = resolvedProvenanceToken,
                                    allowInPlaceUpdates = request.allowInPlaceUpdates,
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
                                    screenState.statusBanner = BuildStudioStatus(
                                        message = ctx.getString(
                                            BuildStudioR.string.world_build_rez_studio_plan_queued_offline_status,
                                            request.projectName,
                                        ),
                                        isError = false,
                                    )
                                }

                                is OfflineOutboxResult.Error -> {
                                    screenState.statusBanner = BuildStudioStatus(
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
                                    resources.getString(BuildStudioR.string.world_build_rez_studio_plan_queue_stage_failed)
                            }
                            screenState.statusBanner = BuildStudioStatus(
                                message = errMsg,
                                isError = true,
                            )
                        } catch (e: Exception) {
                            screenState.statusBanner = BuildStudioStatus(
                                message = ctx.getString(
                                    ViewerResourceBridge.stringResByName("shell_dest_pfs_failed", "Project operation failed: %1\$s"),
                                    e.toUserFacingError(ctx),
                                ),
                                isError = true,
                            )
                        } finally {
                            screenState.isQueueingToOutbox = false
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun OfflineBuildStudioViewportPane(
    modifier: Modifier,
    fillViewportHeight: Boolean,
    screenState: OfflineBuildStudioScreenState,
    state: OfflineBuildStudioState,
    host: ViewerHost?,
    gridKey: String,
    backend: OfflineSceneBuildBackend,
    studioSession: OfflineBuildStudioSession,
    studioAssetResolver: BuildStudioAsyncAssetResolver,
    swatchSession: BuildStudioMaterialSwatchSession,
    effectiveLocalAssetStore: StudioLocalAssetStore,
    projectBaseMaterialProvider: (UUID) -> GltfMaterial?,
    projectMeshBytesProvider: (UUID) -> ByteArray?,
    projectSculptBytesProvider: (UUID) -> ByteArray?,
    deviceTier: DeviceTier,
    memoryBudgetProfile: MemoryBudgetProfile,
    requestedBackend: RenderEngineBackend,
    filamentApiPreference: FilamentGraphicsApi,
    renderSettings: StudioRenderSettings,
    retainedAssetsVersion: Int,
    gizmoConfig: ViewportGizmoConfig,
    gizmoCallbacks: ViewportGizmoCallbacks,
    prims: List<SimObject>,
    selectedPrim: SimObject?,
    advisoryLandImpact: Int,
    viewportContentDescription: String,
    runGuardedAction: (() -> Unit) -> Unit,
    registerAsActiveEngine: ((RenderMemoryTrimmable) -> Unit)?,
    unregisterAsActiveEngine: ((RenderMemoryTrimmable) -> Unit)?,
    prepareHostEnginesForLaunch: ((DeviceTier, MemoryBudgetProfile) -> Unit)?,
    preFlightEvaluator: ((Context, RenderEngineBackend, FilamentGraphicsApi) -> BuildStudioPreFlightDecision)?,
    rendererFactory: ((Context, BuildStudioPreFlightDecision) -> BuildStudioViewportRenderer)?,
) {
    val look = LocalLinkpointLook.current
    val ctx = LocalContext.current
    val resources = ctx.resources

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
    ) {
        val viewportModifier = if (fillViewportHeight) {
            Modifier
                .fillMaxWidth()
                .weight(1f)
        } else if (screenState.force2DFallback) {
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
                cameraState = screenState.cameraState,
                onCameraChange = { screenState.cameraState = it },
                arrayGhostPreview = screenState.arrayGhostPreview,
                sitTargetGhostPreview = screenState.sitTargetGhostPreview,
                particlePreviewOverride = screenState.particlePreviewOverride,
                gizmoConfig = gizmoConfig,
                gizmoCallbacks = gizmoCallbacks,
                onGizmoModeChange = { screenState.gizmoMode = it },
                onGizmoCoordFrameToggle = {
                    state.selectCoordinateFrame(state.gridSettings.frame.next())
                },
                onGizmoSnapToggle = { state.toggleSnap(!state.gridSettings.snapEnabled) },
                onPickHit = { hit ->
                    when (
                        resolveOfflineBuildStudioPickAction(
                            faceDropperActive = screenState.faceDropperActive,
                            copySelectionEnabled = state.copySelectionEnabled,
                            gizmoMode = screenState.gizmoMode,
                            hasSelection = state.selectedLocalIds.isNotEmpty(),
                            hasHit = hit != null,
                        )
                    ) {
                        OfflineBuildStudioPickAction.SAMPLE_FACE_SWATCH -> {
                            hit?.let { resolvedHit ->
                                screenState.faceDropperActive = false
                                screenState.statusBanner = sampleOfflineBuildStudioFaceSwatch(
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
                                    rayStart = screenState.cameraState.eyePosition(),
                                    rayEnd = resolvedHit.worldPoint,
                                    rayTargetId = resolvedHit.fullId ?: resolvedHit.obj.fullId,
                                    surfaceNormal = resolvedHit.normal,
                                    bypassRaycast = false,
                                    rayEndIsIntersection = true,
                                    copyCenters = state.copySelectionCenterCopy,
                                    copyRotates = state.copySelectionRotateCopy,
                                    onError = { screenState.setStatus(it, true) },
                                )
                                if (copied) {
                                    screenState.setStatus(resources.getString(BuildStudioR.string.world_build_studio_status_copied_selection), false)
                                    if (!state.copySelectionKeepTool) {
                                        state.toggleCopySelection(false)
                                    }
                                }
                            }
                        }

                        OfflineBuildStudioPickAction.PIN_MEASURE_POINT -> {
                            hit?.let { resolvedHit ->
                                screenState.pinMeasurePoint(resolvedHit.worldPoint)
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
                selectBySurrounding = state.gridSettings.selectBySurrounding,
                copySelectionEnabled = state.copySelectionEnabled,
                selectedCount = state.selectedLocalIds.size,
                onMarqueeSelect = { ids ->
                    runGuardedAction {
                        val applied = state.applyMarqueeSelection(ids)
                        if (applied.isEmpty()) {
                            screenState.setStatus(resources.getString(BuildStudioR.string.world_build_studio_marquee_none_found), false)
                        }
                    }
                },
                onGroundTap = if (state.copySelectionEnabled && state.selectedLocalIds.isNotEmpty()) {
                    { groundPoint ->
                        val copied = backend.duplicateObjectsOnRay(
                            localIds = state.selectedLocalIds.toList(),
                            rayStart = screenState.cameraState.eyePosition(),
                            rayEnd = groundPoint,
                            surfaceNormal = Vec3(0f, 0f, 1f),
                            bypassRaycast = true,
                            rayEndIsIntersection = true,
                            copyCenters = state.copySelectionCenterCopy,
                            copyRotates = state.copySelectionRotateCopy,
                            onError = { screenState.setStatus(it, true) },
                        )
                        if (copied) {
                            screenState.setStatus(resources.getString(BuildStudioR.string.world_build_studio_status_copied_selection), false)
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
                    screenState.measurePointA = null
                    screenState.measurePointB = null
                },
                onMeasureSwapPins = {
                    if (screenState.measurePointA != null || screenState.measurePointB != null) {
                        val prevA = screenState.measurePointA
                        screenState.measurePointA = screenState.measurePointB
                        screenState.measurePointB = prevA
                    }
                },
                onMeasureAvatarSilhouetteToggle = {
                    screenState.measureShowAvatarSilhouette = !screenState.measureShowAvatarSilhouette
                },
                onMeasureAvatarHeightCycle = {
                    screenState.measureAvatarHeightMeters = ViewportGizmoProjector.nextAvatarHeightPreset(screenState.measureAvatarHeightMeters)
                },
                assetCacheManager = host?.caches,
                localAssetStore = effectiveLocalAssetStore,
                gridKey = gridKey,
                projectBaseMaterialProvider = projectBaseMaterialProvider,
                projectMeshBytesProvider = projectMeshBytesProvider,
                projectSculptBytesProvider = projectSculptBytesProvider,
                editableMeshProvider = state::editableMeshFor,
                assetResolver = studioAssetResolver,
                lightingPreset = screenState.lightingPreset,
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
                paused = screenState.arInspectorSubject != null,
                forceFallback = screenState.force2DFallback,
                onFallbackActivated = { screenState.force2DFallback = true },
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
            if (screenState.faceDropperActive) {
                BuildStudioFaceDropperBar(
                    onCancel = { screenState.faceDropperActive = false },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(
                            top = LocalLinkpointLook.current.densityTokens.menuItemVerticalPadding,
                            start = LocalLinkpointLook.current.densityTokens.screenPadding,
                            end = LocalLinkpointLook.current.densityTokens.screenPadding,
                        ),
                )
            }
        }

        OfflineBuildViewportControlBar(
            hasSelection = state.selectedLocalIds.isNotEmpty(),
            canInspectInAr = prims.isNotEmpty(),
            lightingPreset = screenState.lightingPreset,
            is2DMode = screenState.force2DFallback,
            editLinkedEnabled = state.editLinkedEnabled,
            multiSelectEnabled = state.multiSelectEnabled,
            onToggleEditLinked = { enabled -> runGuardedAction { state.toggleEditLinked(enabled) } },
            onToggleMultiSelect = { enabled -> state.toggleMultiSelect(enabled) },
            onResetCamera = {
                val (targetCenter, targetRadius) = state.computeFocusTargetAndRadius(useSelectionOnly = false)
                screenState.cameraState = BuildStudioCameraState.reset().focusOn(targetCenter, targetRadius)
            },
            onFocusSelection = {
                val (focusCenter, focusRadius) = state.computeFocusTargetAndRadius(useSelectionOnly = true)
                screenState.cameraState = screenState.cameraState.focusOn(focusCenter, focusRadius)
            },
            onSelectLightingPreset = { screenState.lightingPreset = it },
            onToggle2DMode = { screenState.force2DFallback = !screenState.force2DFallback },
            onInspectInAr = {
                val fallbackTitle = ctx.getString(BuildStudioR.string.offline_build_studio_title)
                screenState.arInspectorSubject = ArSpatialSubjectAdapter.fromOfflineBuild(
                    scene = state.scene,
                    advisoryLandImpact = advisoryLandImpact,
                    title = fallbackTitle,
                )
            },
        )
    }
}

@Composable
private fun OfflineBuildStudioLayoutScaffold(
    modifier: Modifier,
    inspectorScrollState: androidx.compose.foundation.ScrollState,
    viewportPane: @Composable (Modifier, Boolean) -> Unit,
    inspectorPane: @Composable (Modifier, Boolean) -> Unit,
    hostSnack: SnackbarHostState?,
    fallbackSnack: SnackbarHostState,
) {
    val density = LocalLinkpointLook.current.densityTokens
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
                HingeSafeModalFrame(
                    modifier = Modifier.fillMaxSize(),
                    fillWindowWhenUnconstrained = true,
                    paneTestTag = "hinge_safe_offline_build_studio_pane",
                ) {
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
                        Box(modifier = paneModifier.testTag("hinge_safe_offline_build_viewport_pane")) {
                            // Compact stacked layout: primary is wrap-height and the inspector
                            // takes the weight(1f) remainder. fillMaxSize() here would expand
                            // the viewport pane to the full container height and starve the
                            // inspector to 0dp; wrap height instead, as in unified scroll.
                            movableViewportPane(
                                if (fillViewportHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth(),
                                fillViewportHeight,
                            )
                        }
                    },
                    secondaryContent = { paneModifier ->
                        Box(modifier = paneModifier.testTag("hinge_safe_offline_build_inspector_pane")) {
                            movableInspectorPane(Modifier.fillMaxSize(), true)
                        }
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

@Composable
private fun rememberStudioAssetResolver(
    controller: OfflineBuildStudioController?,
    host: ViewerHost?,
    gridKey: String,
    memoryBudgetProfile: MemoryBudgetProfile,
    projectBaseMaterialProvider: (UUID) -> GltfMaterial?,
    projectMeshBytesProvider: (UUID) -> ByteArray?,
    projectSculptBytesProvider: (UUID) -> ByteArray?,
    deviceTierProvider: () -> DeviceTier,
): BuildStudioAsyncAssetResolver = remember(
    controller,
    host,
    gridKey,
    memoryBudgetProfile,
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
        deviceTierProvider = deviceTierProvider,
        memoryBudgetProfile = memoryBudgetProfile,
    )
}

private fun resolveOfflineSubObjectMesh(
    obj: SimObject,
    exportMeshBytesProvider: (UUID) -> ByteArray?,
): Pair<PrimMesh?, Boolean> {
    val sculpt = obj.sculpt
    if (sculpt == null || sculpt.kind != SculptKind.MESH) return null to false
    val rawBytes = exportMeshBytesProvider(sculpt.assetId)
    val decoded = rawBytes?.takeIf { it.isNotEmpty() }?.let { bytes ->
        runCatching { LlMesh.decode(asset = bytes, preferred = "high_lod") }.getOrNull()
    }
    if (decoded == null || decoded.faces.isEmpty()) return null to false
    val isRigged = EditableStudioMesh.isRigged(decoded)
    return (if (isRigged) null else PrimMesh(decoded.faces)) to isRigged
}
