package app.linkpoint.viewer.ui

import android.content.Context
import android.view.MotionEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.geometry.Offset
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.InboundShareParser
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.world.shared.GizmoHandleId
import app.linkpoint.viewer.world.shared.MeasurePinId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

data class SharedMediaTarget(
    val hit: PickHit,
    val faceIndex: Int,
    val isHud: Boolean = false,
)

class WorldDragAndStylusState {
    var stylusHoverState by mutableStateOf<StylusHoverState?>(null)
    var activeWorldDropPreview by mutableStateOf<WorldDropAction?>(null)
    var pendingExternalTextureDrop by mutableStateOf<PendingExternalTextureDrop?>(null)
    var viewportOriginInRoot: Offset = Offset.Zero
    private var stylusHoverPickJob: Job? = null
    private var worldDropPickJob: Job? = null

    fun clearPendingExternalTextureDrop(deleteFile: Boolean = true) {
        val prev = pendingExternalTextureDrop
        pendingExternalTextureDrop = null
        if (deleteFile && prev != null) {
            val _ = runCatching { File(prev.stagedFilePath).delete() }
        }
    }

    fun clearStylusHover() {
        stylusHoverPickJob?.cancel()
        stylusHoverPickJob = null
        stylusHoverState = null
    }

    fun clearAllJobs() {
        stylusHoverPickJob?.cancel()
        stylusHoverPickJob = null
        worldDropPickJob?.cancel()
        worldDropPickJob = null
        clearPendingExternalTextureDrop(deleteFile = true)
    }

    fun onStylusHover(
        action: Int,
        x: Float,
        y: Float,
        enabled: Boolean,
        renderer: WorldRenderEngine,
        host: ViewerHost,
        scope: CoroutineScope,
    ) {
        if (action == MotionEvent.ACTION_HOVER_EXIT || !enabled) {
            val _ = renderer.onGizmoStylusHover(MotionEvent.ACTION_HOVER_EXIT, x, y)
            clearStylusHover()
            return
        }
        val gizmoHit = renderer.onGizmoStylusHover(action, x, y)
        if (gizmoHit != null) {
            stylusHoverPickJob?.cancel()
            stylusHoverPickJob = null
            val handleLabel = when (gizmoHit) {
                is GizmoHandleId.Axis -> gizmoHit.axis.name

                is GizmoHandleId.JointPin -> gizmoHit.displayName

                is GizmoHandleId.IkEffector -> gizmoHit.displayName

                is GizmoHandleId.MeasurePin -> when (gizmoHit.pin) {
                    MeasurePinId.POINT_A -> "A"
                    MeasurePinId.POINT_B -> "B"
                }
            }
            stylusHoverState = StylusHoverState(
                xPx = x,
                yPx = y,
                targetLabel = handleLabel,
                isHudTarget = true,
            )
            return
        }
        val prev = stylusHoverState
        stylusHoverState = StylusHoverState(
            xPx = x,
            yPx = y,
            targetLabel = prev?.targetLabel,
            isHudTarget = prev?.isHudTarget == true,
        )
        stylusHoverPickJob?.cancel()
        stylusHoverPickJob = scope.launch {
            val resolved = withContext(Dispatchers.Default) {
                val hudLabel = renderer.pickHudLabelAtScreen(x, y)
                if (hudLabel != null) {
                    hudLabel to true
                } else {
                    val hit = renderer.pickAtScreen(x, y)
                    if (hit != null) {
                        if (!hit.isAvatar) {
                            val targetId = hit.fullId ?: hit.obj.fullId
                            if (host.session.objectPropertiesFor(hit.obj.localId, targetId) == null) {
                                host.session.requestObjectProperties(hit.obj.localId, targetId)
                            }
                        }
                        resolveWorldPickTargetName(host, hit) to false
                    } else {
                        null
                    }
                }
            }
            if (stylusHoverState != null) {
                stylusHoverState = StylusHoverState(
                    xPx = x,
                    yPx = y,
                    targetLabel = resolved?.first,
                    isHudTarget = resolved?.second == true,
                )
            }
        }
    }

    fun createDropTarget(
        context: Context,
        renderer: WorldRenderEngine,
        host: ViewerHost,
        scope: CoroutineScope,
        onFeedback: (message: String, isError: Boolean) -> Unit,
    ): DragAndDropTarget = object : DragAndDropTarget {
        private fun updatePreview(event: DragAndDropEvent, debounceMs: Long) {
            val payload = InventoryDragPayload.fromDragEvent(event)
            if (payload != null) {
                val androidEvent = event.toAndroidDragEvent()
                val (localX, localY) = CockpitDropRouter.toViewportLocalCoordinates(
                    rootX = androidEvent.x,
                    rootY = androidEvent.y,
                    viewportOriginX = viewportOriginInRoot.x,
                    viewportOriginY = viewportOriginInRoot.y,
                )
                val inv = host.session.inventory.value
                val item = inv.findItem(payload.itemId)
                val effType = item?.let { inv.effectiveAssetType(it) } ?: payload.assetType
                val needsRayPick = effType == InventoryActionLogic.ASSET_TEXTURE ||
                    effType == InventoryActionLogic.ASSET_OBJECT ||
                    effType == InventoryActionLogic.ASSET_MESH
                if (!needsRayPick) {
                    worldDropPickJob?.cancel()
                    activeWorldDropPreview = evaluateWorldDrop(host, payload, hit = null)
                    return
                }
                worldDropPickJob?.cancel()
                worldDropPickJob = scope.launch {
                    val hit = withContext(Dispatchers.Default) {
                        renderer.pickAtScreen(localX, localY)
                    }
                    if (effType == InventoryActionLogic.ASSET_TEXTURE && hit != null && !hit.isAvatar) {
                        val targetId = hit.fullId ?: hit.obj.fullId
                        if (host.session.objectPropertiesFor(hit.obj.localId, targetId) == null) {
                            host.session.requestObjectProperties(hit.obj.localId, targetId)
                        }
                    }
                    activeWorldDropPreview = evaluateWorldDrop(host, payload, hit)
                }
                return
            }

            // External cross-app drag: inspect ONLY event.mimeTypes() during hover (never ClipData URIs).
            val externalKind = ExternalDragCoordinator.classifyMimeTypes(event.mimeTypes()) ?: return
            if (externalKind != ExternalDragKind.IMAGE) {
                worldDropPickJob?.cancel()
                activeWorldDropPreview = evaluateExternalWorldDropPreview(
                    host = host,
                    kind = externalKind,
                    hit = null,
                )
                return
            }
            val androidEvent = event.toAndroidDragEvent()
            val (localX, localY) = CockpitDropRouter.toViewportLocalCoordinates(
                rootX = androidEvent.x,
                rootY = androidEvent.y,
                viewportOriginX = viewportOriginInRoot.x,
                viewportOriginY = viewportOriginInRoot.y,
            )
            worldDropPickJob?.cancel()
            worldDropPickJob = scope.launch {
                if (debounceMs > 0L) {
                    delay(debounceMs)
                }
                val hit = withContext(Dispatchers.Default) {
                    renderer.pickAtScreen(localX, localY)
                }
                if (hit != null && !hit.isAvatar) {
                    val targetId = hit.fullId ?: hit.obj.fullId
                    if (host.session.objectPropertiesFor(hit.obj.localId, targetId) == null) {
                        host.session.requestObjectProperties(hit.obj.localId, targetId)
                    }
                }
                activeWorldDropPreview = evaluateExternalWorldDropPreview(
                    host = host,
                    kind = ExternalDragKind.IMAGE,
                    hit = hit,
                )
            }
        }

        override fun onEntered(event: DragAndDropEvent) {
            updatePreview(event, debounceMs = 0L)
        }

        override fun onMoved(event: DragAndDropEvent) {
            updatePreview(event, debounceMs = EXTERNAL_HOVER_PICK_DEBOUNCE_MS)
        }

        override fun onExited(event: DragAndDropEvent) {
            worldDropPickJob?.cancel()
            worldDropPickJob = null
            activeWorldDropPreview = null
        }

        override fun onEnded(event: DragAndDropEvent) {
            worldDropPickJob?.cancel()
            worldDropPickJob = null
            activeWorldDropPreview = null
        }

        override fun onDrop(event: DragAndDropEvent): Boolean {
            worldDropPickJob?.cancel()
            worldDropPickJob = null
            activeWorldDropPreview = null
            val payload = InventoryDragPayload.fromDragEvent(event)
            val androidEvent = event.toAndroidDragEvent()
            val (dropX, dropY) = CockpitDropRouter.toViewportLocalCoordinates(
                rootX = androidEvent.x,
                rootY = androidEvent.y,
                viewportOriginX = viewportOriginInRoot.x,
                viewportOriginY = viewportOriginInRoot.y,
            )
            if (payload == null) {
                return handleExternalWorldDrop(
                    event = event,
                    dropX = dropX,
                    dropY = dropY,
                    context = context,
                    renderer = renderer,
                    host = host,
                    scope = scope,
                    onFeedback = onFeedback,
                )
            }
            scope.launch {
                val (hit, terrainPoint) = withContext(Dispatchers.Default) {
                    val eye = renderer.currentEyePosition()
                    val picked = renderer.pickAtScreen(dropX, dropY)
                    val terrain = renderer.pickTerrainAtScreen(dropX, dropY)
                    CockpitDropRouter.resolveOccludedWorldDropTarget(
                        picked = picked,
                        terrainPoint = terrain,
                        eyePosition = eye,
                    )
                }
                val inv = host.session.inventory.value
                val droppedItem = inv.findItem(payload.itemId)
                val isTextureDrop = droppedItem != null &&
                    inv.effectiveAssetType(droppedItem) == InventoryActionLogic.ASSET_TEXTURE
                val isConnected = host.session.state.value == ConnectionState.CONNECTED
                var loadedInspectInfo: ObjectPropertiesInfo? = null
                if (hit != null && !hit.isAvatar) {
                    val nilUuid = UUID(0L, 0L)
                    val resolvedTargetId = hit.fullId?.takeIf { it != nilUuid }
                        ?: hit.obj.fullId?.takeIf { it != nilUuid }
                        ?: host.session.scene.get(hit.obj.localId)?.fullId?.takeIf { it != nilUuid }
                    val cachedProps = host.session.objectPropertiesFor(hit.obj.localId, resolvedTargetId)
                    if (cachedProps != null) {
                        loadedInspectInfo = cachedProps
                    } else if (isTextureDrop && isConnected && resolvedTargetId != null) {
                        val awaited = CockpitDropRouter.awaitObjectPropertiesForDrop(
                            targetId = resolvedTargetId,
                            objectProperties = host.session.objectProperties,
                            requestProperties = {
                                host.session.requestObjectProperties(
                                    localId = hit.obj.localId,
                                    fullId = resolvedTargetId,
                                    force = true,
                                )
                            },
                        )
                        if (awaited == null) {
                            if (host.session.state.value == ConnectionState.CONNECTED) {
                                onFeedback(CockpitDropRouter.OBJECT_PROPERTIES_TIMEOUT_REASON, true)
                                return@launch
                            }
                        } else {
                            loadedInspectInfo = awaited
                        }
                    } else if (isConnected) {
                        host.session.requestObjectProperties(hit.obj.localId, resolvedTargetId)
                    }
                }
                when (
                    val action = evaluateWorldDrop(
                        host = host,
                        payload = payload,
                        hit = hit,
                        terrainPoint = terrainPoint,
                        hitInspectInfoOverride = loadedInspectInfo,
                    )
                ) {
                    is WorldDropAction.RezObject -> {
                        val result = host.session.rezInventoryItemResult(
                            item = action.item,
                            targetPosition = action.targetPosition,
                            rayStart = renderer.currentEyePosition(),
                            rayTargetId = action.rayTargetId,
                            rayEndIsIntersection = action.targetPosition != null,
                        )
                        val msg = InventoryActionLogic.formatOutfitActionResult(context, result) { ok ->
                            ok.formatLocalizedDetail(
                                context,
                                context.getString(ViewerResourceBridge.stringResByName("world_drop_rezzed_in_world", "Rezzed %1\$s in world."), action.item.name),
                            )
                        }
                        onFeedback(msg, !result.isSuccess)
                    }

                    is WorldDropAction.WearItem -> {
                        val result = host.session.wearItemResult(action.item, replace = false)
                        val msg = InventoryActionLogic.formatOutfitActionResult(context, result) { ok ->
                            ok.formatLocalizedDetail(
                                context,
                                context.getString(ViewerResourceBridge.stringResByName("world_drop_wearing_item", "Wearing %1\$s."), action.item.name),
                            )
                        }
                        onFeedback(msg, !result.isSuccess)
                    }

                    is WorldDropAction.ApplyTexture -> {
                        val liveObj = host.session.scene.get(action.targetLocalId)
                        if (liveObj == null) {
                            onFeedback(context.getString(ViewerResourceBridge.stringResByName("world_drop_target_out_of_range", "Target prim is no longer in range.")), true)
                        } else {
                            applyTextureAssetToPrimFace(
                                host = host,
                                liveObj = liveObj,
                                faceIndex = action.faceIndex,
                                textureAssetId = action.textureAssetId,
                            )
                            onFeedback(action.label.asString(context), false)
                        }
                    }

                    is WorldDropAction.UploadExternalTextureToPrim,
                    is WorldDropAction.UploadExternalTextureToInventory,
                    is WorldDropAction.TeleportExternalSlurl,
                    -> Unit

                    is WorldDropAction.Rejected -> {
                        onFeedback(action.reason.asString(context), true)
                    }
                }
            }
            return true
        }
    }

    private fun handleExternalWorldDrop(
        event: DragAndDropEvent,
        dropX: Float,
        dropY: Float,
        context: Context,
        renderer: WorldRenderEngine,
        host: ViewerHost,
        scope: CoroutineScope,
        onFeedback: (message: String, isError: Boolean) -> Unit,
    ): Boolean {
        val externalKind = ExternalDragCoordinator.classifyMimeTypes(event.mimeTypes())
        if (externalKind == null) {
            onFeedback(context.getString(UiComponentsR.string.world_drop_err_unsupported_type), true)
            return false
        }
        val androidEvent = event.toAndroidDragEvent()
        return when (externalKind) {
            ExternalDragKind.TEXT,
            ExternalDragKind.URI_LIST,
            -> {
                val rawText = ExternalDragCoordinator.extractTextPayload(
                    clipData = androidEvent.clipData,
                    isUriList = externalKind == ExternalDragKind.URI_LIST,
                )
                val parsed = ExternalDragCoordinator.parseExternalTextDrop(
                    rawText = rawText,
                    isUriList = externalKind == ExternalDragKind.URI_LIST,
                    ownPackageName = context.applicationContext.packageName,
                )
                when (parsed) {
                    is ExternalTextDropResult.Slurl -> {
                        val handled = host.handleExternalSlurl(parsed.slurl)
                        if (handled) {
                            onFeedback(context.getString(UiComponentsR.string.world_drop_action_teleport_slurl), false)
                        } else {
                            onFeedback(context.getString(UiComponentsR.string.world_drop_err_no_slurl), true)
                        }
                        handled
                    }

                    else -> {
                        onFeedback(context.getString(UiComponentsR.string.world_drop_err_no_slurl), true)
                        false
                    }
                }
            }

            ExternalDragKind.IMAGE -> {
                if (host.session.state.value != ConnectionState.CONNECTED) {
                    onFeedback(context.getString(UiComponentsR.string.world_drop_err_reconnect_world), true)
                    return false
                }
                // Extract ClipData URIs and request temporary OS drag permissions synchronously
                // inside onDrop before Android recycles the DragEvent.
                val uriStrings = ExternalDragCoordinator.extractImageUriStrings(androidEvent.clipData)
                val permissions = ExternalDragCoordinator.requestDropPermissions(context, androidEvent)
                scope.launch {
                    val outcome = ExternalDragCoordinator.stageExternalImageDrop(
                        context = context,
                        host = host,
                        uriStrings = uriStrings,
                        permissions = permissions,
                    )
                    when (outcome) {
                        is ExternalImageStageOutcome.SingleReady -> {
                            val primTarget = resolveModifiablePrimTargetForDrop(
                                dropX = dropX,
                                dropY = dropY,
                                renderer = renderer,
                                host = host,
                            )
                            clearPendingExternalTextureDrop(deleteFile = true)
                            pendingExternalTextureDrop = PendingExternalTextureDrop(
                                stagedFilePath = outcome.filePath,
                                displayName = outcome.displayName,
                                byteSize = outcome.byteSize,
                                primTarget = primTarget,
                            )
                        }

                        is ExternalImageStageOutcome.BatchReady -> {
                            if (outcome.truncatedCount > 0) {
                                onFeedback(
                                    context.getString(
                                        ViewerResourceBridge.stringResByName(
                                            "inbound_share_batch_truncated",
                                            "First %1\$d images queued (maximum per share).",
                                        ),
                                        InboundShareParser.MAX_SHARED_IMAGE_BATCH_COUNT,
                                    ),
                                    true,
                                )
                            } else if (outcome.oversizedCount > 0) {
                                onFeedback(
                                    context.getString(
                                        ViewerResourceBridge.stringResByName(
                                            "inbound_share_error_too_large",
                                            "Shared image exceeds the %1\$d MB upload limit.",
                                        ),
                                        InboundShareParser.MAX_SHARED_IMAGE_MB,
                                    ),
                                    true,
                                )
                            }
                            host.handleInboundSharedImageBatch(
                                batchDirPath = outcome.batchDirPath,
                                items = outcome.items,
                                sourceAppLabel = null,
                            )
                        }

                        is ExternalImageStageOutcome.TooLarge -> {
                            onFeedback(
                                context.getString(
                                    ViewerResourceBridge.stringResByName(
                                        "inbound_share_error_too_large",
                                        "Shared image exceeds the %1\$d MB upload limit.",
                                    ),
                                    outcome.maxMb,
                                ),
                                true,
                            )
                        }

                        is ExternalImageStageOutcome.InvalidUri -> {
                            onFeedback(
                                context.getString(
                                    ViewerResourceBridge.stringResByName(
                                        "inbound_share_error_invalid_uri",
                                        "Unsupported shared image link.",
                                    ),
                                ),
                                true,
                            )
                        }

                        ExternalImageStageOutcome.Unreadable -> {
                            onFeedback(
                                context.getString(
                                    ViewerResourceBridge.stringResByName(
                                        "inbound_share_error_unreadable",
                                        "Could not read shared image.",
                                    ),
                                ),
                                true,
                            )
                        }
                    }
                }
                true
            }
        }
    }

    private suspend fun resolveModifiablePrimTargetForDrop(
        dropX: Float,
        dropY: Float,
        renderer: WorldRenderEngine,
        host: ViewerHost,
    ): ExternalTexturePrimTarget? {
        val (hit, _) = withContext(Dispatchers.Default) {
            val eye = renderer.currentEyePosition()
            val picked = renderer.pickAtScreen(dropX, dropY)
            val terrain = renderer.pickTerrainAtScreen(dropX, dropY)
            CockpitDropRouter.resolveOccludedWorldDropTarget(
                picked = picked,
                terrainPoint = terrain,
                eyePosition = eye,
            )
        }
        if (hit == null || hit.isAvatar) return null
        val nilUuid = UUID(0L, 0L)
        val resolvedTargetId = hit.fullId?.takeIf { it != nilUuid }
            ?: hit.obj.fullId?.takeIf { it != nilUuid }
            ?: host.session.scene.get(hit.obj.localId)?.fullId?.takeIf { it != nilUuid }
        val rlvaOn = host.rlvaEnabled.value
        val rlvaAllowsEdit = host.session.canEditObjectByRlva(
            localId = hit.obj.localId,
            objectId = resolvedTargetId,
            rlvaEnabled = rlvaOn,
        )
        if (rlvaOn && !rlvaAllowsEdit) return null
        val inspectInfo = host.session.objectPropertiesFor(hit.obj.localId, resolvedTargetId)
            ?: if (resolvedTargetId != null && host.session.state.value == ConnectionState.CONNECTED) {
                CockpitDropRouter.awaitObjectPropertiesForDrop(
                    targetId = resolvedTargetId,
                    objectProperties = host.session.objectProperties,
                    requestProperties = {
                        host.session.requestObjectProperties(
                            localId = hit.obj.localId,
                            fullId = resolvedTargetId,
                            force = true,
                        )
                    },
                )
            } else {
                null
            }
        if (inspectInfo == null) return null
        val canModify = ObjectPermissionsLogic.canModifyObject(
            inspectInfo = inspectInfo,
            agentId = host.session.selfId,
            activeGroupId = host.session.activeGroupId.value,
        )
        if (!canModify) return null
        val targetName = inspectInfo.name.takeIf { it.isNotBlank() }
            ?: resolveWorldPickTargetName(host, hit)
        return ExternalTexturePrimTarget(
            localId = hit.obj.localId,
            objectId = resolvedTargetId,
            targetName = targetName,
            faceIndex = hit.faceIndex,
        )
    }

    private companion object {
        const val EXTERNAL_HOVER_PICK_DEBOUNCE_MS = 48L
    }
}

private fun resolveWorldPickTargetName(
    host: ViewerHost,
    hit: PickHit,
    unnamedObjectLabel: String = "Unnamed object",
    nearbyResidentLabel: String = "Nearby resident",
): String {
    val targetId = hit.fullId ?: hit.obj.fullId
    if (hit.isAvatar) {
        return targetId?.let { host.session.knownName(it) }?.takeIf { it.isNotBlank() }
            ?: hit.obj.text?.lineSequence()?.firstOrNull()?.trim()?.takeIf { it.isNotBlank() }
            ?: nearbyResidentLabel
    }
    val props = host.session.objectPropertiesFor(hit.obj.localId, targetId)
    return props?.name?.takeIf { it.isNotBlank() }
        ?: targetId?.let { host.session.knownName(it) }?.takeIf { it.isNotBlank() }
        ?: hit.obj.text?.lineSequence()?.firstOrNull()?.trim()?.takeIf { it.isNotBlank() }
        ?: unnamedObjectLabel
}

private fun evaluateExternalWorldDropPreview(
    host: ViewerHost,
    kind: ExternalDragKind,
    hit: PickHit?,
): WorldDropAction {
    val rlvaOn = host.rlvaEnabled.value
    val targetId = hit?.fullId ?: hit?.obj?.fullId
    val inspectInfo = if (hit != null && !hit.isAvatar) {
        host.session.objectPropertiesFor(hit.obj.localId, targetId)
    } else {
        null
    }
    val targetName = hit?.let { resolveWorldPickTargetName(host, it) }
    return CockpitDropRouter.resolveExternalWorldDropPreview(
        kind = kind,
        isConnected = host.session.state.value == ConnectionState.CONNECTED,
        hit = hit,
        hitTargetName = targetName,
        hitInspectInfo = inspectInfo,
        selfId = host.session.selfId,
        activeGroupId = host.session.activeGroupId.value,
        rlvaEnabled = rlvaOn,
        rlvaAllowsEdit = host.session.canEditObjectByRlva(
            localId = hit?.obj?.localId,
            objectId = targetId,
            rlvaEnabled = rlvaOn,
        ),
    )
}

private fun evaluateWorldDrop(
    host: ViewerHost,
    payload: InventoryDragPayload,
    hit: PickHit?,
    terrainPoint: Vec3? = null,
    hitInspectInfoOverride: ObjectPropertiesInfo? = null,
): WorldDropAction {
    val rlvaOn = host.rlvaEnabled.value
    val rlvaEngine = host.session.rlva
    val targetId = hit?.fullId ?: hit?.obj?.fullId
    val inspectInfo = hitInspectInfoOverride ?: if (hit != null && !hit.isAvatar) {
        host.session.objectPropertiesFor(hit.obj.localId, targetId)
    } else {
        null
    }
    val targetName = hit?.let {
        hitInspectInfoOverride?.name?.takeIf { name -> name.isNotBlank() }
            ?: resolveWorldPickTargetName(host, it)
    }
    return CockpitDropRouter.resolveWorldDropAction(
        payload = payload,
        inv = host.session.inventory.value,
        isConnected = host.session.state.value == ConnectionState.CONNECTED,
        hit = hit,
        hitTargetName = targetName,
        hitInspectInfo = inspectInfo,
        selfId = host.session.selfId,
        activeGroupId = host.session.activeGroupId.value,
        rlvaEnabled = rlvaOn,
        rlvaAllowsRez = rlvaEngine.canRez(),
        rlvaAllowsEdit = host.session.canEditObjectByRlva(
            localId = hit?.obj?.localId,
            objectId = targetId,
            rlvaEnabled = rlvaOn,
        ),
        rlvaAllowsAddOutfit = rlvaEngine.canAddOutfit(),
        rlvaAllowsAddAttach = rlvaEngine.canAddAttach(),
        terrainPoint = terrainPoint,
    )
}
