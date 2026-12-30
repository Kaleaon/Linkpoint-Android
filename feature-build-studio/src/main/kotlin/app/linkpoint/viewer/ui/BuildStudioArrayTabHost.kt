package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.ProceduralArrayConfig
import app.linkpoint.core.scene.ProceduralArrayGhostPreview
import app.linkpoint.core.scene.ProceduralArraySolver
import app.linkpoint.core.scene.ProceduralArraySourceMode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.host.ViewerResourceBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Live Build Studio host for [BuildStudioTab.ARRAY].
 * Computes the parametric layout locally, publishes translucent cyan 3D ghost previews to the
 * active renderer without sending any network packets, validates preflight constraints, executes
 * batch creation via [LiveSessionBuildBackend], and records a single reversible undo entry.
 */
@Composable
fun BuildStudioArrayTabHost(
    session: ViewerSession,
    backend: BuildMutationBackend,
    selectedObject: SimObject?,
    isConnected: Boolean,
    rlvaAllowsRez: Boolean,
    sourceObjectModifiable: Boolean,
    batchCreationHistory: BuildBatchCreationHistory,
    onBatchCreated: () -> Unit,
    onSelectObject: (SimObject) -> Unit,
    onUpdateArrayGhostPreview: (ProceduralArrayGhostPreview?) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val parcel by session.parcel.collectAsStateWithLifecycle()
    val agentPos by session.agentPosition.collectAsStateWithLifecycle()

    val defaultOrigin = remember(selectedObject, agentPos) {
        selectedObject?.position ?: run {
            val base = agentPos ?: Vec3(128f, 128f, 25f)
            Vec3(base.x + 2.5f, base.y, base.z)
        }
    }

    BuildStudioArrayTabController(
        backend = backend,
        selectedObject = selectedObject,
        defaultOrigin = defaultOrigin,
        isLiveSession = true,
        isConnected = isConnected,
        rlvaAllowsRez = rlvaAllowsRez,
        sourceObjectModifiable = sourceObjectModifiable,
        parcel = parcel,
        selfId = session.selfId,
        onUpdateArrayGhostPreview = onUpdateArrayGhostPreview,
        onGenerationSucceeded = { result, config ->
            if (result.createdLocalIds.isNotEmpty()) {
                batchCreationHistory.record(
                    BuildBatchCreationEntry(
                        createdLocalIds = result.createdLocalIds,
                        mode = config.mode,
                        wasLinked = result.linked,
                    ),
                )
                onBatchCreated()
                result.createdLocalIds.firstOrNull()?.let { rootId ->
                    session.scene.get(rootId)?.let(onSelectObject)
                }
            }
        },
        onStatus = onStatus,
        modifier = modifier,
    )
}

/**
 * Offline Build Studio host for [BuildStudioTab.ARRAY].
 * Commits generated prims atomically through [OfflineSceneBuildBackend] with a single
 * `OfflineSceneHistory` undo entry and publishes live ghost previews to the offline viewport.
 */
@Composable
fun OfflineBuildStudioArrayTabHost(
    backend: OfflineSceneBuildBackend,
    selectedPrim: SimObject?,
    onUpdateArrayGhostPreview: (ProceduralArrayGhostPreview?) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val defaultOrigin = remember(selectedPrim) {
        selectedPrim?.position ?: Vec3(0f, 0f, 0.5f)
    }

    BuildStudioArrayTabController(
        backend = backend,
        selectedObject = selectedPrim,
        defaultOrigin = defaultOrigin,
        isLiveSession = false,
        isConnected = backend.canMutate,
        rlvaAllowsRez = true,
        sourceObjectModifiable = true,
        parcel = null,
        selfId = null,
        onUpdateArrayGhostPreview = onUpdateArrayGhostPreview,
        onGenerationSucceeded = { _, _ -> },
        onStatus = onStatus,
        modifier = modifier,
    )
}

@Composable
private fun BuildStudioArrayTabController(
    backend: BuildMutationBackend,
    selectedObject: SimObject?,
    defaultOrigin: Vec3,
    isLiveSession: Boolean,
    isConnected: Boolean,
    rlvaAllowsRez: Boolean,
    sourceObjectModifiable: Boolean,
    parcel: ParcelInfo?,
    selfId: UUID?,
    onUpdateArrayGhostPreview: (ProceduralArrayGhostPreview?) -> Unit,
    onGenerationSucceeded: (ProceduralArrayCreateResult, ProceduralArrayConfig) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val resources = LocalContext.current.resources
    val scope = rememberCoroutineScope()

    var config by remember { mutableStateOf(ProceduralArrayConfig()) }
    var sourceMode by remember(selectedObject != null) {
        mutableStateOf(
            if (selectedObject != null) {
                ProceduralArraySourceMode.SELECTED_PRIM
            } else {
                ProceduralArraySourceMode.PRESET
            },
        )
    }
    var selectedPreset by remember { mutableStateOf(PrimPreset.BOX) }
    var autoLink by remember { mutableStateOf(true) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableStateOf<ProceduralArrayCreateProgress?>(null) }
    var partialCreatedLocalIds by remember { mutableStateOf<List<Long>>(emptyList()) }

    val effectiveSourceMode = if (selectedObject != null) {
        sourceMode
    } else {
        ProceduralArraySourceMode.PRESET
    }
    val baseParams = remember(effectiveSourceMode, selectedObject, selectedPreset) {
        if (effectiveSourceMode == ProceduralArraySourceMode.SELECTED_PRIM && selectedObject != null) {
            selectedObject.params
        } else {
            PrimParams(
                pathCurve = selectedPreset.pathCurve,
                profileCurve = selectedPreset.profileCurve,
                pathScaleX = (200 - selectedPreset.pathScaleX) * 0.01f,
                pathScaleY = (200 - selectedPreset.pathScaleY) * 0.01f,
            )
        }
    }
    val baseScale = remember(effectiveSourceMode, selectedObject) {
        if (effectiveSourceMode == ProceduralArraySourceMode.SELECTED_PRIM && selectedObject != null) {
            selectedObject.scale
        } else {
            Vec3(0.5f, 0.5f, 0.5f)
        }
    }
    val baseRotation = remember(effectiveSourceMode, selectedObject) {
        if (effectiveSourceMode == ProceduralArraySourceMode.SELECTED_PRIM && selectedObject != null) {
            selectedObject.rotation
        } else {
            Quat.IDENTITY
        }
    }

    val solution = remember(defaultOrigin, config, baseScale, baseRotation) {
        ProceduralArraySolver.solve(
            origin = defaultOrigin,
            baseRotation = baseRotation,
            baseScale = baseScale,
            config = config,
        )
    }
    val effectiveSourceModifiable = if (effectiveSourceMode == ProceduralArraySourceMode.SELECTED_PRIM) {
        sourceObjectModifiable
    } else {
        true
    }
    val preflight = remember(
        solution,
        autoLink,
        isLiveSession,
        isConnected,
        rlvaAllowsRez,
        effectiveSourceModifiable,
        parcel,
        selfId,
    ) {
        ProceduralArraySolver.evaluatePreflight(
            solution = solution,
            autoLink = autoLink,
            isLiveSession = isLiveSession,
            isConnected = isConnected,
            rlvaAllowsRez = rlvaAllowsRez,
            sourceObjectModifiable = effectiveSourceModifiable,
            parcel = parcel,
            selfId = selfId,
        )
    }

    val ghostPreview = remember(solution, baseParams, activeJob) {
        if (activeJob != null || solution.instances.isEmpty()) {
            null
        } else {
            ProceduralArrayGhostPreview(
                params = baseParams,
                instances = solution.instances,
                guideCenter = solution.guideCenter,
            )
        }
    }

    LaunchedEffect(ghostPreview) {
        onUpdateArrayGhostPreview(ghostPreview)
    }
    DisposableEffect(Unit) {
        onDispose {
            activeJob?.cancel()
            onUpdateArrayGhostPreview(null)
        }
    }

    BuildStudioArrayTab(
        config = config,
        onConfigChange = { config = it },
        sourceMode = effectiveSourceMode,
        onSourceModeChange = { sourceMode = it },
        selectedPreset = selectedPreset,
        onSelectedPresetChange = { selectedPreset = it },
        hasSelectedPrim = selectedObject != null,
        autoLink = autoLink,
        onAutoLinkChange = { autoLink = it },
        solution = solution,
        preflight = preflight,
        isGenerating = activeJob != null,
        progress = progress,
        partialCreatedLocalIds = partialCreatedLocalIds,
        onGenerate = {
            if (activeJob != null || !preflight.canGenerate) return@BuildStudioArrayTab
            partialCreatedLocalIds = emptyList()
            val trackedIds = mutableListOf<Long>()
            val request = ProceduralArrayCreateRequest(
                mode = config.mode,
                instances = solution.instances,
                sourceLocalId = if (effectiveSourceMode == ProceduralArraySourceMode.SELECTED_PRIM) {
                    selectedObject?.localId
                } else {
                    null
                },
                preset = selectedPreset,
                autoLink = preflight.effectiveAutoLink,
            )
            progress = ProceduralArrayCreateProgress(
                createdCount = 0,
                totalCount = solution.instances.size,
                phase = ProceduralArrayCreatePhase.REZZING,
            )
            activeJob = scope.launch {
                try {
                    val result = backend.createProceduralArray(
                        request = request,
                        onProgress = { step ->
                            progress = step
                            for (id in step.createdLocalIds) {
                                if (id !in trackedIds) {
                                    val _ = trackedIds.add(id)
                                }
                            }
                        },
                    )
                    if (result.succeeded) {
                        onGenerationSucceeded(result, config)
                        val count = result.createdLocalIds.size
                        val statusMsg = if (result.linked) {
                            resources.getQuantityString(
                                ViewerResourceBridge.pluralResByName("world_build_array_status_generated_linked", "Generated and linked %1\$d prim.", "Generated and linked %1\$d prims."),
                                count,
                                count,
                            )
                        } else {
                            resources.getQuantityString(
                                ViewerResourceBridge.pluralResByName("world_build_array_status_generated", "Generated %1\$d prim.", "Generated %1\$d prims."),
                                count,
                                count,
                            )
                        }
                        onStatus(statusMsg, false)
                    } else if (result.cancelled) {
                        partialCreatedLocalIds = result.createdLocalIds.ifEmpty { trackedIds.toList() }
                        onStatus(
                            resources.getString(ViewerResourceBridge.stringResByName("world_build_array_status_cancelled", "Array generation cancelled.")),
                            true,
                        )
                    } else {
                        partialCreatedLocalIds = result.createdLocalIds.ifEmpty { trackedIds.toList() }
                        onStatus(
                            result.errorMessageRes?.let(resources::getString)
                                ?: result.errorMessage
                                ?: resources.getString(ViewerResourceBridge.stringResByName("world_build_array_status_failed", "Array generation failed.")),
                            true,
                        )
                    }
                } catch (ce: CancellationException) {
                    partialCreatedLocalIds = trackedIds.toList()
                    onStatus(
                        resources.getString(ViewerResourceBridge.stringResByName("world_build_array_status_cancelled", "Array generation cancelled.")),
                        true,
                    )
                    throw ce
                } finally {
                    activeJob = null
                    progress = null
                }
            }
        },
        onCancelGenerate = {
            activeJob?.cancel()
        },
        onCleanupPartial = {
            val toDelete = partialCreatedLocalIds
            if (toDelete.isNotEmpty()) {
                var deletedCount = 0
                for (localId in toDelete) {
                    if (backend.deleteObject(localId) { err -> onStatus(err, true) }) {
                        deletedCount += 1
                    }
                }
                partialCreatedLocalIds = emptyList()
                onStatus(
                    resources.getQuantityString(
                        ViewerResourceBridge.pluralResByName("world_build_array_status_cleaned_partial", "Deleted %1\$d partial prim.", "Deleted %1\$d partial prims."),
                        deletedCount,
                        deletedCount,
                    ),
                    false,
                )
            }
        },
        modifier = modifier,
    )
}

fun replayBuildStudioBatchCreationUndo(
    backend: BuildMutationBackend,
    resources: android.content.res.Resources,
    history: BuildBatchCreationHistory,
    onReject: () -> Unit,
    onStatus: (String, Boolean) -> Unit,
    onUndone: () -> Unit,
) {
    val entry = history.undo() ?: return
    if (!backend.canMutate) {
        history.record(entry)
        onReject()
        onStatus(resources.getString(ViewerResourceBridge.stringResByName("shell_reconnecting_action_unavailable", "Reconnecting to simulator. Please wait until connected.")), true)
        return
    }
    var deletedCount = 0
    for (localId in entry.createdLocalIds.asReversed()) {
        if (backend.deleteObject(localId) { err -> onStatus(err, true) }) {
            deletedCount += 1
        }
    }
    onUndone()
    onStatus(
        resources.getQuantityString(
            ViewerResourceBridge.pluralResByName("world_build_array_status_undone", "Undid array generation (%1\$d prim deleted).", "Undid array generation (%1\$d prims deleted)."),
            deletedCount,
            deletedCount,
        ),
        false,
    )
}
