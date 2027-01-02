package app.linkpoint.core

import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

/**
 * Returns true when the current agent is authorized to modify [parcel] properties,
 * access/ban lists, or return objects (parcel owner, authorized group officer, or estate owner).
 */
internal fun ViewerSession.canManageParcelImpl(parcel: ParcelInfo? = this@canManageParcelImpl._parcel.value): Boolean = run {
    app.linkpoint.core.model.canManageParcel(
        parcel = parcel,
        selfId = selfId,
        groups = _groups.value,
        estateOwnerId = _estateCovenant.value?.estateOwnerId,
    )
}

/**
 * Returns true when the current agent is allowed to terraform [parcel] in [region].
 * Blocks edits when [RegionInfo.blockTerraform] is true and permits edits when
 * [canManageParcel] or [ParcelFlags.ALLOW_TERRAFORM] is true.
 */
internal fun ViewerSession.canTerraformCurrentParcelImpl(
    parcel: ParcelInfo? = this@canTerraformCurrentParcelImpl._parcel.value,
    region: RegionInfo? = this@canTerraformCurrentParcelImpl._region.value,
): Boolean = run {
    if (!worldInteractionRlvaGate.canModifyLandOrReturnObjects().isAllowed) return@run false
    app.linkpoint.core.model.canTerraformParcel(
        region = region,
        parcel = parcel,
        selfId = selfId,
        groups = _groups.value,
        estateOwnerId = _estateCovenant.value?.estateOwnerId,
    )
}

/**
 * Returns true when the current agent is authorized to list, edit, or cancel a sale on [parcel]
 * (direct owner or owning-group member with `GP_LAND_SET_SALE_INFO`).
 */
internal fun ViewerSession.canSetParcelSaleImpl(parcel: ParcelInfo? = this@canSetParcelSaleImpl._parcel.value): Boolean = run {
    app.linkpoint.core.model.canSetParcelSale(
        parcel = parcel,
        selfId = selfId,
        groups = _groups.value,
    )
}

/**
 * Returns true when the current agent is authorized to permanently abandon/release [parcel]
 * (direct owner or owning-group member with `GP_LAND_RELEASE`).
 */
internal fun ViewerSession.canReleaseParcelImpl(parcel: ParcelInfo? = this@canReleaseParcelImpl._parcel.value): Boolean = run {
    app.linkpoint.core.model.canReleaseParcel(
        parcel = parcel,
        selfId = selfId,
        groups = _groups.value,
    )
}

/**
 * Returns true when the current agent is authorized to subdivide or join [parcel]
 * (direct owner, estate owner, or owning-group member with `GP_LAND_DIVIDE_JOIN`).
 */
internal fun ViewerSession.canDivideOrJoinParcelImpl(parcel: ParcelInfo? = this@canDivideOrJoinParcelImpl._parcel.value): Boolean = run {
    app.linkpoint.core.model.canDivideOrJoinParcel(
        parcel = parcel,
        selfId = selfId,
        groups = _groups.value,
        estateOwnerId = _estateCovenant.value?.estateOwnerId,
    )
}

/**
 * List, update, or cancel a sale on the current parcel via `ParcelPropertiesUpdate` scoped strictly
 * to [ParcelUpdateFlags.SALE] so unrelated parcel metadata, media URLs, and landing points stay intact.
 */
internal fun ViewerSession.setParcelForSaleImpl(
    forSale: Boolean,
    salePrice: Int,
    authBuyerId: UUID? = null,
): Boolean {
    if (!worldInteractionRlvaGate.requireRlvaLandEditAllowed().isAllowed) return false
    if (_state.value != ConnectionState.CONNECTED || circuit == null) return false
    val cur = _parcel.value ?: return false
    if (cur.localId < 0 || !canSetParcelSale(cur)) return false
    if (forSale && salePrice < 0) return false
    val updatedFlags =
        if (forSale) {
            cur.parcelFlags or ParcelFlags.FOR_SALE
        } else {
            cur.parcelFlags and ParcelFlags.FOR_SALE.inv()
        }
    val effectivePrice = if (forSale) salePrice else 0
    val effectiveBuyer = if (forSale) (authBuyerId ?: Messages.NULL_UUID) else Messages.NULL_UUID
    circuit!!.send(
        Messages.parcelPropertiesUpdate(
            agentId = agentId,
            sessionId = sessionId,
            localId = cur.localId,
            updateFlags = ParcelUpdateFlags.SALE,
            parcelFlags = updatedFlags,
            salePrice = effectivePrice,
            name = cur.name,
            description = cur.description,
            musicUrl = cur.musicUrl,
            mediaUrl = cur.mediaUrl,
            mediaId = cur.media?.mediaId ?: UUID(0L, 0L),
            mediaAutoScale = cur.media?.autoScale ?: true,
            groupId = cur.groupId ?: UUID(0L, 0L),
            passPrice = cur.passPrice,
            passHours = cur.passHours,
            landingType = cur.landingType,
            userLocation = cur.userLocation,
            userLookAt = cur.userLookAt,
            authBuyerId = effectiveBuyer,
        ),
    )
    val parcelLabel = cur.name.ifBlank { "Parcel" }
    if (forSale) {
        system(SystemChatReason.UpdatedParcelSale(parcelLabel, effectivePrice))
    } else {
        system(SystemChatReason.CanceledParcelSale(parcelLabel))
    }
    return true
}

internal fun ViewerSession.requestParcelAccessListsImpl() {
    requireConnected()
    val localId = _parcel.value?.localId ?: return
    if (localId < 0) return
    circuit!!.send(Messages.parcelAccessListRequest(agentId, sessionId, localId, flags = ParcelAccessFlags.ACCESS, sequenceId = 1))
    circuit!!.send(Messages.parcelAccessListRequest(agentId, sessionId, localId, flags = ParcelAccessFlags.BAN, sequenceId = 2))
}

internal fun ViewerSession.updateParcelAccessListImpl(isBanList: Boolean, entries: List<ParcelAccessEntry>): Boolean {
    if (!worldInteractionRlvaGate.requireRlvaLandEditAllowed().isAllowed) return false
    val cur = _parcel.value ?: return false
    if (cur.localId < 0 || !canManageParcel(cur)) return false
    requireConnected()
    val flags = if (isBanList) ParcelAccessFlags.BAN else ParcelAccessFlags.ACCESS
    circuit!!.send(Messages.parcelAccessListUpdate(agentId, sessionId, cur.localId, flags, entries))
    requestParcelAccessLists()
    return true
}

/**
 * Requests parcel Allowed (`AL_ALLOW_EXPERIENCE`) and Blocked (`AL_BLOCK_EXPERIENCE`)
 * Experience lists for the current parcel. Does nothing on grids without Experience support.
 */
internal fun ViewerSession.requestParcelExperienceListsImpl() {
    requireConnected()
    val currentCircuit = circuit ?: return
    val localId = _parcel.value?.localId ?: return
    if (localId < 0) return
    if (!_parcelExperiences.value.capabilitiesAvailable) return
    synchronized(experienceSummariesLock) {
        _parcelExperiences.update { cur ->
            val switchedParcel = cur.parcelLocalId != localId
            cur.copy(
                parcelLocalId = localId,
                allowedIds = if (switchedParcel) emptyList() else cur.allowedIds,
                blockedIds = if (switchedParcel) emptyList() else cur.blockedIds,
                summaries = cur.summaries + experienceSummaryCache.toMap(),
                loading = true,
                error = null,
            )
        }
    }
    currentCircuit.send(
        Messages.parcelAccessListRequest(
            agentId = agentId,
            sessionId = sessionId,
            localId = localId,
            flags = ParcelAccessFlags.ALLOW_EXPERIENCE,
            sequenceId = 3,
        ),
    )
    currentCircuit.send(
        Messages.parcelAccessListRequest(
            agentId = agentId,
            sessionId = sessionId,
            localId = localId,
            flags = ParcelAccessFlags.BLOCK_EXPERIENCE,
            sequenceId = 4,
        ),
    )
}

/**
 * Replaces the current parcel's Allowed (`AL_ALLOW_EXPERIENCE`) or Blocked
 * (`AL_BLOCK_EXPERIENCE`) Experience list via `ParcelAccessListUpdate` and refreshes both lists.
 */
internal fun ViewerSession.updateParcelExperienceListImpl(blocked: Boolean, experienceIds: List<UUID>): Boolean {
    if (!worldInteractionRlvaGate.requireRlvaLandEditAllowed().isAllowed) return false
    val cur = _parcel.value ?: return false
    if (cur.localId < 0 || !canManageParcel(cur)) return false
    if (!_parcelExperiences.value.capabilitiesAvailable) return false
    requireConnected()
    val uniqueIds = experienceIds.filter { it != Messages.NULL_UUID }.distinct()
    val flags = if (blocked) ParcelAccessFlags.BLOCK_EXPERIENCE else ParcelAccessFlags.ALLOW_EXPERIENCE
    val entries = uniqueIds.map { ParcelAccessEntry(agentId = it) }
    circuit!!.send(Messages.parcelAccessListUpdate(agentId, sessionId, cur.localId, flags, entries))
    synchronized(experienceSummariesLock) {
        _parcelExperiences.update { state ->
            state.copy(
                parcelLocalId = cur.localId,
                allowedIds = if (blocked) state.allowedIds.filterNot { it in uniqueIds } else uniqueIds,
                blockedIds = if (blocked) uniqueIds else state.blockedIds.filterNot { it in uniqueIds },
                summaries = experienceSummaryCache.toMap(),
                loaded = true,
                error = null,
            )
        }
    }
    if (uniqueIds.isNotEmpty() && !_capabilities.value["GetExperienceInfo"].isNullOrBlank()) {
        val _ = scope.launch(Dispatchers.IO) {
            fetchUncachedExperienceSummaries(uniqueIds)
        }
    }
    requestParcelExperienceLists()
    return true
}

/** Return objects on the current parcel (returnType: 2=Owner, 4=Group, 8=Other, 16=Selected owner list). */
internal fun ViewerSession.returnParcelObjectsImpl(returnType: Long, ownerIds: List<UUID> = emptyList()): Boolean {
    if (!worldInteractionRlvaGate.requireRlvaLandEditAllowed().isAllowed) return false
    val cur = _parcel.value ?: return false
    if (cur.localId < 0 || !canManageParcel(cur)) return false
    requireConnected()
    val effectiveReturnType = if (ownerIds.isNotEmpty()) ParcelReturnType.LIST else returnType
    circuit!!.send(Messages.parcelReturnObjects(agentId, sessionId, cur.localId, effectiveReturnType, ownerIds))
    clearParcelObjectHighlightImpl()
    system(SystemChatReason.RequestedParcelObjectReturn)
    return true
}

/**
 * Request the simulator to select/highlight objects on the current parcel (`ParcelSelectObjects`, Low 202).
 * Simulator replies with one or more `ForceObjectSelect` (`Low 205`) packets carrying matching object local IDs.
 */
internal fun ViewerSession.selectParcelObjectsImpl(
    returnType: Long,
    ownerIds: List<UUID> = emptyList(),
    label: String = "",
    primCount: Int? = null,
): Boolean {
    if (!worldInteractionRlvaGate.requireRlvaLandEditAllowed().isAllowed) return false
    val cur = _parcel.value ?: return false
    if (cur.localId < 0 || !canManageParcel(cur)) return false
    requireConnected()
    val effectiveReturnType = if (ownerIds.isNotEmpty()) ParcelReturnType.LIST else returnType
    circuit!!.send(Messages.parcelSelectObjects(agentId, sessionId, cur.localId, effectiveReturnType, ownerIds))
    // Publish highlight before ids: ids are the commit point observers await, so
    // seeing the new id set must imply the matching highlight state is already set.
    _parcelObjectHighlight.value = ParcelObjectHighlightState(
        parcelLocalId = cur.localId,
        returnType = effectiveReturnType,
        ownerIds = ownerIds.toSet(),
        label = label,
        primCount = primCount,
        objectCount = 0,
    )
    _parcelHighlightedLocalIds.value = emptySet()
    return true
}

/** Clears active 3D parcel object highlight state immediately. */
internal fun ViewerSession.clearParcelObjectHighlightImpl() {
    // Highlight first, ids last (commit point): an observer that sees ids empty
    // must already see a null highlight, not the stale pre-clear state.
    if (_parcelObjectHighlight.value != null) {
        _parcelObjectHighlight.value = null
    }
    if (_parcelHighlightedLocalIds.value.isNotEmpty()) {
        _parcelHighlightedLocalIds.value = emptySet()
    }
}

/** Request per-owner prim counts for the current parcel (`ParcelObjectOwnersRequest`, Low 56). */
internal fun ViewerSession.requestParcelObjectOwnersImpl() {
    requireConnected()
    val localId = _parcel.value?.localId ?: return
    if (localId < 0) return
    circuit!!.send(Messages.parcelObjectOwnersRequest(agentId, sessionId, localId))
}

/** Request live parcel dwell / traffic score for the current parcel (`ParcelDwellRequest`, Low 218). */
internal fun ViewerSession.requestParcelDwellImpl() {
    val c = circuit ?: return
    if (_state.value != ConnectionState.CONNECTED) return
    val cur = _parcel.value ?: return
    if (cur.localId < 0) return
    c.send(Messages.parcelDwellRequest(agentId, sessionId, cur.localId, cur.parcelId ?: Messages.NULL_UUID))
}

/** Set the parcel's auto-return timer in minutes (`ParcelSetOtherCleanTime`, Low 200; 0 disables). */
internal fun ViewerSession.setParcelAutoReturnImpl(minutes: Int): Boolean {
    if (!worldInteractionRlvaGate.requireRlvaLandEditAllowed().isAllowed) return false
    val cur = _parcel.value ?: return false
    if (cur.localId < 0 || !canManageParcel(cur)) return false
    requireConnected()
    circuit!!.send(Messages.parcelSetOtherCleanTime(agentId, sessionId, cur.localId, minutes.coerceAtLeast(0)))
    return true
}

/**
 * Apply a terraform brush centered on [target] (or our avatar's current region position when
 * [target] is null). Uses [height] when provided (e.g. locked Flatten elevation), clamps
 * bounds to the active region size (256m standard or OpenSim varregion), and checks
 * [canTerraformCurrentParcel] before sending `ModifyLand`.
 *
 * Returns `true` if a `ModifyLand` packet was sent, or `false` if terraforming is blocked.
 */
internal fun ViewerSession.terraformLandImpl(
    action: TerraformAction,
    brushSize: Int = 1,
    seconds: Float = 0.25f,
    radiusMeters: Float = 4f,
    target: Vec3? = null,
    height: Float? = null,
): Boolean {
    if (!worldInteractionRlvaGate.requireRlvaLandEditAllowed().isAllowed) return false
    if (!canTerraformCurrentParcel()) return false
    requireConnected()
    val localId = _parcel.value?.localId ?: -1
    val pos = target ?: _agentPosition.value
    val (regionMaxX, regionMaxY) = activeRegionBounds()
    val x = (pos?.x ?: 128f).coerceIn(0f, regionMaxX)
    val y = (pos?.y ?: 128f).coerceIn(0f, regionMaxY)
    val z = (height ?: pos?.z ?: 25f).takeIf { it.isFinite() } ?: 25f
    val r = radiusMeters.coerceIn(1f, 16f)
    circuit!!.send(
        Messages.modifyLand(
            agentId = agentId,
            sessionId = sessionId,
            localId = localId,
            action = action.code,
            brushSize = brushSize.coerceIn(0, 2),
            seconds = seconds.coerceIn(0.05f, 2.0f),
            height = z,
            west = (x - r).coerceIn(0f, regionMaxX),
            south = (y - r).coerceIn(0f, regionMaxY),
            east = (x + r).coerceIn(0f, regionMaxX),
            north = (y + r).coerceIn(0f, regionMaxY),
        ),
    )
    system(SystemChatReason.TerraformedLand(action))
    return true
}

/**
 * Apply a terraform [action] across an arbitrary selected land rectangle [bounds] (`ModifyLand`,
 * Low 124). Clamps `west`, `south`, `east`, and `north` to [activeRegionBounds], rejects inverted
 * or non-finite bounds, and enforces RLVa, [canTerraformCurrentParcel], and an active simulator
 * connection before sending the packet.
 *
 * Returns `true` if a `ModifyLand` packet was sent, or `false` if blocked or invalid.
 */
internal fun ViewerSession.terraformLandSelectionImpl(
    action: TerraformAction,
    bounds: ParcelSelectionBounds,
    brushSize: Int = 1,
    seconds: Float = 0.25f,
    height: Float? = null,
    parcel: ParcelInfo? = null,
): Boolean {
    if (!worldInteractionRlvaGate.requireRlvaLandEditAllowed().isAllowed) return false
    val targetParcel = parcel ?: _parcel.value
    if (!canTerraformCurrentParcel(parcel = targetParcel, region = _region.value)) return false
    val currentCircuit = circuit
    if (_state.value != ConnectionState.CONNECTED || currentCircuit == null) return false
    if (!bounds.west.isFinite() || !bounds.south.isFinite() || !bounds.east.isFinite() || !bounds.north.isFinite()) {
        return false
    }
    if (bounds.west >= bounds.east || bounds.south >= bounds.north) return false
    val (regionMaxX, regionMaxY) = activeRegionBounds()
    val clampedWest = bounds.west.coerceIn(0f, regionMaxX)
    val clampedSouth = bounds.south.coerceIn(0f, regionMaxY)
    val clampedEast = bounds.east.coerceIn(0f, regionMaxX)
    val clampedNorth = bounds.north.coerceIn(0f, regionMaxY)
    if (clampedWest >= clampedEast || clampedSouth >= clampedNorth) return false
    val localId = targetParcel?.localId ?: -1
    val z = (height ?: _agentPosition.value?.z ?: 25f).takeIf { it.isFinite() } ?: 25f
    currentCircuit.send(
        Messages.modifyLand(
            agentId = agentId,
            sessionId = sessionId,
            localId = localId,
            action = action.code,
            brushSize = brushSize.coerceIn(0, 2),
            seconds = seconds.coerceIn(0.05f, 2.0f),
            height = z,
            west = clampedWest,
            south = clampedSouth,
            east = clampedEast,
            north = clampedNorth,
        ),
    )
    system(SystemChatReason.TerraformedLand(action))
    return true
}

/** Request the simulator to undo the agent's last terrain brush stroke (`UndoLand`, Low 77). */
internal fun ViewerSession.undoTerraformImpl() {
    if (!worldInteractionRlvaGate.requireRlvaLandEditAllowed().isAllowed) return
    requireConnected()
    circuit!!.send(Messages.undoLand(agentId, sessionId))
    system(SystemChatReason.RequestedTerrainUndo)
}
