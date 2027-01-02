package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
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
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SitTargetAvatarHeight
import app.linkpoint.core.scene.SitTargetGhostInstance
import app.linkpoint.core.scene.SitTargetGhostPreview
import app.linkpoint.core.scene.SitTargetLslGenerator
import app.linkpoint.core.scene.SitTargetMode
import app.linkpoint.core.scene.SitTargetScriptOptions
import app.linkpoint.core.scene.SitTargetSeatConfig
import app.linkpoint.core.scene.SitTargetSolver
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR

/**
 * Live Build Studio host for [BuildStudioTab.SIT_TARGET].
 * Computes posed 3D ghost avatar previews client-side (zero simulator packets), supports both
 * single-prim `llSitTarget` and multi-seat linkset `llLinkSitTarget` authoring, and deploys via
 * [BuildMutationBackend.deployTaskScript].
 */
@Composable
fun BuildStudioSitTargetTabHost(
    session: ViewerSession,
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    propsMap: Map<UUID, ObjectInspectInfo>,
    isConnected: Boolean,
    canModify: Boolean,
    onUpdateSitTargetGhostPreview: (SitTargetGhostPreview?) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    host: ViewerHost? = null,
    modifier: Modifier = Modifier,
) {
    val linksetMembers = remember(selectedObject.localId, selectedObject.parentId, session.scene.version) {
        session.scene.linksetMembers(selectedObject).ifEmpty { listOf(selectedObject) }
    }
    BuildStudioSitTargetTabController(
        backend = backend,
        selectedObject = selectedObject,
        linksetMembers = linksetMembers,
        propsMap = propsMap,
        isConnected = isConnected,
        canModify = canModify,
        onUpdateSitTargetGhostPreview = onUpdateSitTargetGhostPreview,
        onStatus = onStatus,
        host = host,
        modifier = modifier,
    )
}

/**
 * Offline Build Studio host for [BuildStudioTab.SIT_TARGET].
 * Publishes live posed ghost avatars to the offline viewport and stages generated LSL scripts
 * into local task inventory via [OfflineSceneBuildBackend.deployTaskScript].
 */
@Composable
fun OfflineBuildStudioSitTargetTabHost(
    state: OfflineBuildStudioState,
    backend: OfflineSceneBuildBackend,
    selectedPrim: SimObject,
    propsMap: Map<UUID, ObjectInspectInfo>,
    onUpdateSitTargetGhostPreview: (SitTargetGhostPreview?) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val linksetMembers = remember(selectedPrim.localId, selectedPrim.parentId, state.revision) {
        state.scene.linksetMembers(selectedPrim).ifEmpty { listOf(selectedPrim) }
    }
    val canModify = !state.isPrimLocked(selectedPrim.localId)
    BuildStudioSitTargetTabController(
        backend = backend,
        selectedObject = selectedPrim,
        linksetMembers = linksetMembers,
        propsMap = propsMap,
        isConnected = backend.canMutate,
        canModify = canModify,
        onUpdateSitTargetGhostPreview = onUpdateSitTargetGhostPreview,
        onStatus = onStatus,
        host = null,
        modifier = modifier,
    )
}

@Composable
private fun BuildStudioSitTargetTabController(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    linksetMembers: List<SimObject>,
    propsMap: Map<UUID, ObjectInspectInfo>,
    isConnected: Boolean,
    canModify: Boolean,
    onUpdateSitTargetGhostPreview: (SitTargetGhostPreview?) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    host: ViewerHost?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val readOnlyMsg = viewerStringResource(
        "world_build_studio_features_read_only",
        "You do not have modify permission for this object.",
    )
    val copiedMsg = stringResource(BuildStudioR.string.world_build_studio_sit_target_copied)
    val deployedSingleMsg = stringResource(BuildStudioR.string.world_build_studio_sit_target_deployed)
    val deployedLinksetMsg = stringResource(BuildStudioR.string.world_build_studio_sit_target_deployed_linkset)

    val rootPrim = remember(linksetMembers, selectedObject) {
        linksetMembers.firstOrNull { it.parentId == 0L } ?: linksetMembers.firstOrNull() ?: selectedObject
    }
    val linksetKey = remember(rootPrim.localId, linksetMembers) {
        rootPrim.localId to linksetMembers.map { it.localId }
    }

    var mode by remember(rootPrim.localId) { mutableStateOf(SitTargetMode.SINGLE_PRIM) }
    var avatarHeight by remember { mutableStateOf(SitTargetAvatarHeight.AVERAGE) }
    var precision by remember { mutableStateOf(SitTargetStepPrecision.FINE) }
    var scriptOptions by remember(rootPrim.localId) { mutableStateOf(SitTargetScriptOptions()) }
    var activeSeatLocalId by remember(selectedObject.localId) { mutableStateOf(selectedObject.localId) }
    var deploying by remember { mutableStateOf(false) }

    var seatsByLocalId by remember(linksetKey) {
        mutableStateOf(
            buildInitialSeatMap(
                members = linksetMembers,
                selectedObject = selectedObject,
                propsMap = propsMap,
            ),
        )
    }

    val effectiveActiveLocalId = if (mode == SitTargetMode.SINGLE_PRIM) {
        selectedObject.localId
    } else if (seatsByLocalId.containsKey(activeSeatLocalId)) {
        activeSeatLocalId
    } else {
        selectedObject.localId
    }

    val orderedSeats = remember(linksetMembers, seatsByLocalId) {
        linksetMembers.mapIndexed { idx, prim ->
            seatsByLocalId[prim.localId] ?: defaultSeatForPrim(
                prim = prim,
                linkNumber = idx + 1,
                enabled = prim.localId == selectedObject.localId,
                propsMap = propsMap,
            )
        }
    }

    val activeSeat = seatsByLocalId[effectiveActiveLocalId]
        ?: orderedSeats.firstOrNull { it.primLocalId == effectiveActiveLocalId }
        ?: defaultSeatForPrim(
            prim = selectedObject,
            linkNumber = 1,
            enabled = true,
            propsMap = propsMap,
        )

    val activePrim = remember(linksetMembers, effectiveActiveLocalId, selectedObject) {
        linksetMembers.firstOrNull { it.localId == effectiveActiveLocalId } ?: selectedObject
    }

    val generatedLsl = remember(mode, activeSeat, orderedSeats, scriptOptions) {
        when (mode) {
            SitTargetMode.SINGLE_PRIM -> SitTargetLslGenerator.generateSinglePrim(
                seat = activeSeat,
                options = scriptOptions,
            )

            SitTargetMode.LINKSET_SEATS -> SitTargetLslGenerator.generateLinkset(
                seats = orderedSeats,
                options = scriptOptions,
            )
        }
    }

    // Build purely client-side 3D ghost avatar preview instances (zero simulator packets).
    val ghostPreview = remember(mode, activeSeat, orderedSeats, linksetMembers, rootPrim, avatarHeight, effectiveActiveLocalId) {
        val primById = linksetMembers.associateBy { it.localId }
        val instances = ArrayList<SitTargetGhostInstance>()
        when (mode) {
            SitTargetMode.SINGLE_PRIM -> {
                if (activeSeat.enabled) {
                    val (worldPos, worldRot) = SitTargetSolver.resolvePrimWorldTransform(selectedObject, rootPrim)
                    val _ = instances.add(
                        SitTargetSolver.solveGhostInstance(
                            seat = activeSeat,
                            primWorldPosition = worldPos,
                            primWorldRotation = worldRot,
                            height = avatarHeight,
                            isActive = true,
                        ),
                    )
                }
            }

            SitTargetMode.LINKSET_SEATS -> {
                for (seat in orderedSeats) {
                    if (!seat.enabled) continue
                    val prim = primById[seat.primLocalId] ?: continue
                    val (worldPos, worldRot) = SitTargetSolver.resolvePrimWorldTransform(prim, rootPrim)
                    val _ = instances.add(
                        SitTargetSolver.solveGhostInstance(
                            seat = seat,
                            primWorldPosition = worldPos,
                            primWorldRotation = worldRot,
                            height = avatarHeight,
                            isActive = seat.primLocalId == effectiveActiveLocalId,
                        ),
                    )
                }
            }
        }
        if (instances.isEmpty()) null else SitTargetGhostPreview(instances = instances)
    }

    LaunchedEffect(ghostPreview) {
        onUpdateSitTargetGhostPreview(ghostPreview)
    }
    DisposableEffect(Unit) {
        onDispose {
            onUpdateSitTargetGhostPreview(null)
        }
    }

    BuildStudioSitTargetTab(
        mode = mode,
        onModeChange = { nextMode ->
            mode = nextMode
            if (nextMode == SitTargetMode.LINKSET_SEATS && !seatsByLocalId.containsKey(activeSeatLocalId)) {
                activeSeatLocalId = selectedObject.localId
            }
        },
        seats = orderedSeats,
        activeSeatLocalId = effectiveActiveLocalId,
        onSelectSeatLocalId = { localId ->
            activeSeatLocalId = localId
            val existing = seatsByLocalId[localId]
            if (existing != null && !existing.enabled) {
                seatsByLocalId = seatsByLocalId + (localId to existing.copy(enabled = true))
            }
        },
        activeSeat = activeSeat,
        onUpdateActiveSeat = { updated ->
            seatsByLocalId = seatsByLocalId + (effectiveActiveLocalId to updated.clamped())
        },
        avatarHeight = avatarHeight,
        onAvatarHeightChange = { avatarHeight = it },
        precision = precision,
        onPrecisionChange = { precision = it },
        scriptOptions = scriptOptions,
        onScriptOptionsChange = { scriptOptions = it },
        generatedLsl = generatedLsl,
        deploying = deploying,
        canDeploy = isConnected && canModify,
        onSnapToTop = {
            val snappedOffset = SitTargetSolver.snapToTopOffset(activePrim.scale)
            seatsByLocalId = seatsByLocalId + (
                effectiveActiveLocalId to activeSeat.copy(
                    enabled = true,
                    offset = snappedOffset,
                ).clamped()
                )
        },
        onCopyLsl = {
            val cm = context.getSystemService(ClipboardManager::class.java)
            cm?.setPrimaryClip(ClipData.newPlainText("Linkpoint Sit Target LSL", generatedLsl))
            onStatus(copiedMsg, false)
        },
        onDeployScript = {
            if (!isConnected) {
                onStatus(backend.disconnectedMessage, true)
                return@BuildStudioSitTargetTab
            }
            if (!canModify) {
                onStatus(readOnlyMsg, true)
                return@BuildStudioSitTargetTab
            }
            val deployTarget = if (mode == SitTargetMode.LINKSET_SEATS) rootPrim else selectedObject
            val scriptName = if (mode == SitTargetMode.LINKSET_SEATS) {
                "Linkpoint Linkset Sit Targets"
            } else {
                "Linkpoint Sit Target"
            }
            val successMsg = if (mode == SitTargetMode.LINKSET_SEATS) {
                deployedLinksetMsg
            } else {
                deployedSingleMsg
            }
            deploying = true
            scope.launch {
                try {
                    val result = backend.deployTaskScript(
                        localId = deployTarget.localId,
                        objectId = deployTarget.fullId,
                        name = scriptName,
                        source = generatedLsl,
                        onError = { err -> onStatus(err, true) },
                    )
                    val err = result.errorMessage
                    if (result.success) {
                        onStatus(successMsg, false)
                    } else if (err != null) {
                        onStatus(err, true)
                    }
                } catch (e: CancellationException) {
                    throw e
                } finally {
                    deploying = false
                }
            }
        },
        host = host,
        modifier = modifier,
    )
}

private fun buildInitialSeatMap(
    members: List<SimObject>,
    selectedObject: SimObject,
    propsMap: Map<UUID, ObjectInspectInfo>,
): Map<Long, SitTargetSeatConfig> {
    val map = LinkedHashMap<Long, SitTargetSeatConfig>(members.size)
    members.forEachIndexed { idx, prim ->
        map[prim.localId] = defaultSeatForPrim(
            prim = prim,
            linkNumber = idx + 1,
            enabled = prim.localId == selectedObject.localId,
            propsMap = propsMap,
        )
    }
    return map
}

private fun defaultSeatForPrim(
    prim: SimObject,
    linkNumber: Int,
    enabled: Boolean,
    propsMap: Map<UUID, ObjectInspectInfo>,
): SitTargetSeatConfig {
    val resolvedName = prim.fullId?.let { propsMap[it]?.name }?.ifBlank { null }
        ?: "Prim #${prim.localId}"
    return SitTargetSeatConfig(
        linkNumber = linkNumber,
        primLocalId = prim.localId,
        primName = resolvedName,
        enabled = enabled,
        offset = SitTargetSolver.snapToTopOffset(prim.scale),
    )
}
