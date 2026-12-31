package app.linkpoint.core

import app.linkpoint.core.image.PromotionDispatchStatus
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.ExtendedMeshFlags
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.PARAMS_LIGHT
import app.linkpoint.core.scene.PARAMS_LIGHT_IMAGE
import app.linkpoint.core.scene.PARAMS_REFLECTION_PROBE
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PhysicalMaterial
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID
import kotlin.random.Random

/**
 * Match newly arrived root prims from `ObjectUpdate` against pending [rezPrim] requests,
 * expire stale entries past [POST_REZ_PERMISSIONS_TIMEOUT_MS], and send `ObjectPermissions`
 * with the saved [CreationPermissionCategory.OBJECTS] defaults.
 */
internal fun ViewerSession.onSceneObjectsUpdated() {
    val activeCircuit = this@onSceneObjectsUpdated.circuit ?: return
    if (this@onSceneObjectsUpdated._state.value != ConnectionState.CONNECTED) return
    val nowMs = this@onSceneObjectsUpdated.monotonicClock()
    val matched = ArrayList<Pair<Long, CategoryDefaultPermissions>>()

    synchronized(worldState.pendingPostRezLock) {
        if (worldState.pendingPostRezPermissions.isEmpty()) return
        // Drop expired or stale-circuit entries cleanly without touching unrelated objects.
        val iter = worldState.pendingPostRezPermissions.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.circuit !== activeCircuit || nowMs - entry.createdAtMs > ViewerSessionBuildStudioHandler.POST_REZ_PERMISSIONS_TIMEOUT_MS) {
                iter.remove()
            }
        }
        if (worldState.pendingPostRezPermissions.isEmpty()) {
            worldState.appliedPostRezLocalIds.clear()
            return
        }

        val claimedThisPass = HashSet<Long>()
        val matchIter = worldState.pendingPostRezPermissions.iterator()
        while (matchIter.hasNext()) {
            val entry = matchIter.next()
            val localId = findNewlyRezzedPrimLocalId(entry, claimedThisPass)
            if (localId != null) {
                val _ = claimedThisPass.add(localId)
                val _ = worldState.appliedPostRezLocalIds.add(localId)
                val _ = matched.add(localId to entry.permissions)
                matchIter.remove()
            }
        }
        if (worldState.appliedPostRezLocalIds.size > ViewerSessionBuildStudioHandler.MAX_APPLIED_POST_REZ_IDS) {
            worldState.appliedPostRezLocalIds.clear()
        }
    }

    for ((localId, perms) in matched) {
        applyPostRezDefaultPermissions(localId, perms)
    }
}

private fun ViewerSession.findNewlyRezzedPrimLocalId(
    entry: PendingPostRezPermissions,
    claimedThisPass: Set<Long>,
): Long? {
    val maxDistSq = ViewerSessionBuildStudioHandler.POST_REZ_MATCH_RADIUS_METERS * ViewerSessionBuildStudioHandler.POST_REZ_MATCH_RADIUS_METERS
    var bestCreateSelectedId: Long? = null
    var bestCreateSelectedDistSq = Float.POSITIVE_INFINITY
    var bestShapeMatchId: Long? = null
    var bestShapeMatchDistSq = Float.POSITIVE_INFINITY

    this@findNewlyRezzedPrimLocalId.scene.forEachObject { obj ->
        if (
            obj.pcode != PCode.PRIM ||
            obj.parentId != 0L ||
            obj.attachmentPoint != 0 ||
            obj.localId in entry.knownLocalIds ||
            obj.localId in worldState.appliedPostRezLocalIds ||
            obj.localId in claimedThisPass
        ) {
            return@forEachObject
        }
        val dx = obj.position.x - entry.rezTarget.x
        val dy = obj.position.y - entry.rezTarget.y
        val dz = obj.position.z - entry.rezTarget.z
        val distSq = dx * dx + dy * dy + dz * dz
        if (distSq > maxDistSq) return@forEachObject

        if ((obj.updateFlags and SimObject.FLAGS_CREATE_SELECTED) != 0L) {
            if (distSq < bestCreateSelectedDistSq) {
                bestCreateSelectedId = obj.localId
                bestCreateSelectedDistSq = distSq
            }
            return@forEachObject
        }

        val params = obj.params
        if (
            params.pathCurve == entry.preset.pathCurve &&
            (params.profileCurve and 0x0F) == (entry.preset.profileCurve and 0x0F)
        ) {
            if (distSq < bestShapeMatchDistSq) {
                bestShapeMatchId = obj.localId
                bestShapeMatchDistSq = distSq
            }
        }
    }
    return bestCreateSelectedId ?: bestShapeMatchId
}

private fun ViewerSession.applyPostRezDefaultPermissions(
    localId: Long,
    permissions: CategoryDefaultPermissions,
) {
    val clean = permissions.sanitized()
    val desiredNextOwner = clean.nextOwnerMask and ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS
    val clearNextOwner = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS and desiredNextOwner.inv()
    val setsBitsBeyondTransferOnly = (desiredNextOwner and ObjectPermissionsLogic.PERM_TRANSFER.inv()) != 0L
    if (setsBitsBeyondTransferOnly) {
        // Enable desired bits first so the simulator's Copy/Transfer invariant is satisfied before clearing.
        updateObjectPermissions(
            localId = localId,
            field = ObjectPermissionsLogic.FIELD_NEXT_OWNER,
            set = true,
            mask = desiredNextOwner,
        )
    }
    if (clearNextOwner != 0L) {
        updateObjectPermissions(
            localId = localId,
            field = ObjectPermissionsLogic.FIELD_NEXT_OWNER,
            set = false,
            mask = clearNextOwner,
        )
    }
    if (clean.groupMask != 0L) {
        updateObjectPermissions(
            localId = localId,
            field = ObjectPermissionsLogic.FIELD_GROUP,
            set = true,
            mask = clean.groupMask,
        )
    }
    if (clean.everyoneMask != 0L) {
        updateObjectPermissions(
            localId = localId,
            field = ObjectPermissionsLogic.FIELD_EVERYONE,
            set = true,
            mask = clean.everyoneMask,
        )
    }
}

/**
 * Rez a prim of [preset] 2 meters ahead of the avatar with [addFlags] (for example
 * [SimObject.FLAGS_CREATE_SELECTED]) and return the computed world-space rez target,
 * or `null` without transmitting a packet when RLVa `@rez=n` blocks rezzing.
 */
internal fun ViewerSession.rezPrimImpl(preset: PrimPreset, addFlags: Long): Vec3? {
    requireConnected()
    if (!rlva.canRez()) {
        _notices.tryEmit(
            ViewerNotice.Error(
                "Rezzing objects is blocked by RLVa restrictions.",
                typedReason = SessionNoticeReason.RlvaRezRestricted,
            ),
        )
        return null
    }
    val p = _agentPosition.value
    val ox = p?.x ?: 128f
    val oy = p?.y ?: 128f
    val oz = p?.z ?: 30f
    val dx = kotlin.math.cos(bodyYaw) * 2.0f
    val dy = kotlin.math.sin(bodyYaw) * 2.0f
    val rezTarget = Vec3(ox + dx, oy + dy, oz)
    val activeGroup = _activeGroupId.value ?: UUID(0, 0)
    val activeCircuit = circuit!!
    val objectDefaults = defaultCreationPermissions().objects
    if (objectDefaults.needsPostRezPermissionsUpdate()) {
        val knownIds = HashSet<Long>()
        scene.forEachObject { obj ->
            if (obj.pcode == PCode.PRIM && obj.parentId == 0L) {
                val _ = knownIds.add(obj.localId)
            }
        }
        val nowMs = monotonicClock()
        synchronized(worldState.pendingPostRezLock) {
            while (worldState.pendingPostRezPermissions.size >= ViewerSessionBuildStudioHandler.MAX_PENDING_POST_REZ_ENTRIES) {
                val _ = worldState.pendingPostRezPermissions.removeFirst()
            }
            worldState.pendingPostRezPermissions.addLast(
                PendingPostRezPermissions(
                    circuit = activeCircuit,
                    rezTarget = rezTarget,
                    preset = preset,
                    permissions = objectDefaults,
                    knownLocalIds = knownIds,
                    createdAtMs = nowMs,
                ),
            )
        }
    }
    activeCircuit.send(
        Messages.objectAdd(
            agentId = agentId,
            sessionId = sessionId,
            groupId = activeGroup,
            addFlags = addFlags,
            pathCurve = preset.pathCurve,
            profileCurve = preset.profileCurve,
            pathScaleX = preset.pathScaleX,
            pathScaleY = preset.pathScaleY,
            bypassRaycast = true,
            rayStartX = ox,
            rayStartY = oy,
            rayStartZ = oz + 0.5f,
            rayEndX = rezTarget.x,
            rayEndY = rezTarget.y,
            rayEndZ = rezTarget.z,
        ),
    )
    system(SystemChatReason.RezzedPrimPreset(preset))
    return rezTarget
}

/** Minimum platform width in meters (Second Life prim scale minimum). */
const val REZ_PLATFORM_MIN_WIDTH_METERS: Float = 0.01f

/** Maximum platform width in meters (Second Life prim scale maximum). */
const val REZ_PLATFORM_MAX_WIDTH_METERS: Float = 64f

/** Default platform width in meters (matches Firestorm FSCmdLinePlatformSize default). */
const val REZ_PLATFORM_DEFAULT_WIDTH_METERS: Float = 5f

/** Platform box thickness along Z in meters. */
const val REZ_PLATFORM_THICKNESS_METERS: Float = 0.5f

/**
 * Rez a solid walkable box platform scaled to `([widthMeters], [widthMeters], 0.5)` centered
 * horizontally at the avatar's X/Y position and directly beneath the avatar's feet along Z,
 * clamped to valid region bounds (`0..256` X/Y, `0..4096` Z).
 *
 * Enforces [requireConnected], RLVa `@rez=n` restrictions (emitting
 * [SessionNoticeReason.RlvaRezRestricted] and returning `null` when restricted), and
 * [defaultCreationPermissions] for newly rezzed objects.
 */
internal fun ViewerSession.rezPlatformImpl(
    widthMeters: Float = REZ_PLATFORM_DEFAULT_WIDTH_METERS,
    addFlags: Long = 0L,
): Vec3? {
    requireConnected()
    if (!rlva.canRez()) {
        _notices.tryEmit(
            ViewerNotice.Error(
                "Rezzing objects is blocked by RLVa restrictions.",
                typedReason = SessionNoticeReason.RlvaRezRestricted,
            ),
        )
        return null
    }
    val clampedWidth = (if (widthMeters.isFinite()) widthMeters else REZ_PLATFORM_DEFAULT_WIDTH_METERS)
        .coerceIn(REZ_PLATFORM_MIN_WIDTH_METERS, REZ_PLATFORM_MAX_WIDTH_METERS)
    val p = _agentPosition.value
    val ox = p?.x ?: 128f
    val oy = p?.y ?: 128f
    val oz = p?.z ?: 30f
    val avatarHeight = selfAvatarBoundingSize().z
    val feetZ = oz - (avatarHeight * 0.5f)
    val platformCenterZ = feetZ - (REZ_PLATFORM_THICKNESS_METERS * 0.5f)
    val targetX = ox.coerceIn(0f, 256f)
    val targetY = oy.coerceIn(0f, 256f)
    val targetZ = platformCenterZ.coerceIn(0f, 4096f)
    val rezTarget = Vec3(targetX, targetY, targetZ)
    val activeGroup = _activeGroupId.value ?: UUID(0, 0)
    val activeCircuit = circuit!!
    val objectDefaults = defaultCreationPermissions().objects
    if (objectDefaults.needsPostRezPermissionsUpdate()) {
        val knownIds = HashSet<Long>()
        scene.forEachObject { obj ->
            if (obj.pcode == PCode.PRIM && obj.parentId == 0L) {
                val _ = knownIds.add(obj.localId)
            }
        }
        val nowMs = monotonicClock()
        synchronized(worldState.pendingPostRezLock) {
            while (worldState.pendingPostRezPermissions.size >= ViewerSessionBuildStudioHandler.MAX_PENDING_POST_REZ_ENTRIES) {
                val _ = worldState.pendingPostRezPermissions.removeFirst()
            }
            worldState.pendingPostRezPermissions.addLast(
                PendingPostRezPermissions(
                    circuit = activeCircuit,
                    rezTarget = rezTarget,
                    preset = PrimPreset.BOX,
                    permissions = objectDefaults,
                    knownLocalIds = knownIds,
                    createdAtMs = nowMs,
                ),
            )
        }
    }
    activeCircuit.send(
        Messages.objectAdd(
            agentId = agentId,
            sessionId = sessionId,
            groupId = activeGroup,
            addFlags = addFlags,
            pathCurve = PrimPreset.BOX.pathCurve,
            profileCurve = PrimPreset.BOX.profileCurve,
            pathScaleX = PrimPreset.BOX.pathScaleX,
            pathScaleY = PrimPreset.BOX.pathScaleY,
            bypassRaycast = true,
            rayStartX = targetX,
            rayStartY = targetY,
            rayStartZ = oz.coerceIn(0f, 4096f),
            rayEndX = rezTarget.x,
            rayEndY = rezTarget.y,
            rayEndZ = rezTarget.z,
            scaleX = clampedWidth,
            scaleY = clampedWidth,
            scaleZ = REZ_PLATFORM_THICKNESS_METERS,
        ),
    )
    val widthText = formatPlatformDimension(clampedWidth)
    system(SystemChatReason.RezzedSkyPlatform(widthText))
    return rezTarget
}

private fun formatPlatformDimension(widthMeters: Float): String {
    val rounded = kotlin.math.round(widthMeters * 100f) / 100f
    return if (rounded == rounded.toInt().toFloat()) {
        rounded.toInt().toString()
    } else {
        String.format(java.util.Locale.ROOT, "%.2f", rounded).trimEnd('0').trimEnd('.')
    }
}
internal fun ViewerSession.rezFoliageImpl(
    pcode: Int,
    speciesId: Int?,
    addFlags: Long = 0L,
    random: Random = Random.Default,
): Vec3? {
    val spec = resolveFoliageRezSpec(pcode, speciesId, random)
    requireConnected()
    if (!rlva.canRez()) {
        _notices.tryEmit(
            ViewerNotice.Error(
                "Rezzing objects is blocked by RLVa restrictions.",
                typedReason = SessionNoticeReason.RlvaRezRestricted,
            ),
        )
        return null
    }
    val p = _agentPosition.value
    val ox = p?.x ?: 128f
    val oy = p?.y ?: 128f
    val oz = p?.z ?: 30f
    val rezTarget = Vec3(ox + kotlin.math.cos(bodyYaw) * 2.0f, oy + kotlin.math.sin(bodyYaw) * 2.0f, oz)
    circuit!!.send(
        Messages.objectAdd(
            agentId = agentId,
            sessionId = sessionId,
            groupId = _activeGroupId.value ?: UUID(0, 0),
            pcode = spec.wirePcode,
            addFlags = addFlags,
            bypassRaycast = true,
            rayStartX = ox, rayStartY = oy, rayStartZ = oz + 0.5f,
            rayEndX = rezTarget.x, rayEndY = rezTarget.y, rayEndZ = rezTarget.z,
            scaleX = spec.scaleX, scaleY = spec.scaleY, scaleZ = spec.scaleZ,
            state = spec.speciesId,
        ),
    )
    system(SystemChatReason.RezzedFoliage(spec.speciesName))
    return rezTarget
}

internal fun ViewerSession.duplicateObjectImpl(localId: Long, offset: Vec3 = Vec3(0.5f, 0f, 0f)): Boolean = duplicateObjects(listOf(localId), offset)

fun ViewerSession.duplicateObjects(
    localIds: List<Long>,
    offset: Vec3 = Vec3(0.5f, 0f, 0f),
    dupFlags: Long = 0L,
): Boolean {
    requireConnected()
    val ids = localIds.distinct().take(255)
    if (ids.isEmpty()) return false
    if (!rlva.canRez()) {
        _notices.tryEmit(
            ViewerNotice.Error(
                "Rezzing objects is blocked by RLVa restrictions.",
                typedReason = SessionNoticeReason.RlvaRezRestricted,
            ),
        )
        return false
    }
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(ids)) return false
    val activeGroup = _activeGroupId.value ?: UUID(0, 0)
    circuit!!.send(Messages.objectDuplicate(agentId, sessionId, ids, offset, dupFlags = dupFlags, groupId = activeGroup))
    system(SystemChatReason.DuplicatedObjects(count = ids.size, singleLocalId = ids.singleOrNull()))
    return true
}

fun ViewerSession.duplicateObjectsOnRay(
    localIds: List<Long>,
    rayStart: Vec3,
    rayEnd: Vec3,
    rayTargetId: UUID = UUID(0, 0),
    bypassRaycast: Boolean = false,
    rayEndIsIntersection: Boolean = false,
    copyCenters: Boolean = false,
    copyRotates: Boolean = false,
    dupFlags: Long = 0L,
): Boolean {
    requireConnected()
    val ids = localIds.distinct().take(255)
    if (ids.isEmpty()) return false
    if (!rlva.canRez()) {
        _notices.tryEmit(
            ViewerNotice.Error(
                "Rezzing objects is blocked by RLVa restrictions.",
                typedReason = SessionNoticeReason.RlvaRezRestricted,
            ),
        )
        return false
    }
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(ids)) return false
    val activeGroup = _activeGroupId.value ?: UUID(0, 0)
    circuit!!.send(
        Messages.objectDuplicateOnRay(
            agentId = agentId,
            sessionId = sessionId,
            localIds = ids,
            rayStart = rayStart,
            rayEnd = rayEnd,
            groupId = activeGroup,
            bypassRaycast = bypassRaycast,
            rayEndIsIntersection = rayEndIsIntersection,
            copyCenters = copyCenters,
            copyRotates = copyRotates,
            rayTargetId = rayTargetId,
            dupFlags = dupFlags,
        ),
    )
    system(SystemChatReason.CopiedObjectsOntoSurface(count = ids.size, singleLocalId = ids.singleOrNull()))
    return true
}

/** Link two or more prims into a single linkset (`ObjectLink`, Low 115). The first ID becomes the root prim. */
internal fun ViewerSession.linkObjectsImpl(localIds: List<Long>) {
    requireConnected()
    if (localIds.size < 2) return
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(localIds)) return
    circuit!!.send(Messages.objectLink(agentId, sessionId, localIds))
    system(SystemChatReason.LinkedObjects(count = localIds.size, rootLocalId = localIds.first()))
}

internal fun ViewerSession.delinkObjectsImpl(localIds: List<Long>) {
    requireConnected()
    if (localIds.isEmpty()) return
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(localIds)) return
    circuit!!.send(Messages.objectDelink(agentId, sessionId, localIds))
    system(SystemChatReason.DelinkedObjects(count = localIds.size))
}

/** Update a permission field on an in-world object (`ObjectPermissions`, Low 105). */
internal fun ViewerSession.updateObjectPermissionsImpl(
    localId: Long,
    field: Int,
    set: Boolean,
    mask: Long,
    override: Boolean = false,
) {
    requireConnected()
    if (mask == 0L) return
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(localId = localId)) return
    circuit!!.send(Messages.objectPermissions(agentId, sessionId, listOf(localId), field, set, mask, override))
    scene.get(localId)?.fullId?.let { oid ->
        val updated = objectPropertiesBacking.computeIfPresent(oid) { _, cur ->
            when (field) {
                ObjectPermissionsLogic.FIELD_OWNER -> cur.copy(
                    ownerMask = if (set) (cur.ownerMask or mask) else (cur.ownerMask and mask.inv()),
                )

                ObjectPermissionsLogic.FIELD_GROUP -> cur.copy(
                    groupMask = if (set) (cur.groupMask or mask) else (cur.groupMask and mask.inv()),
                )

                ObjectPermissionsLogic.FIELD_EVERYONE -> cur.copy(
                    everyoneMask = if (set) (cur.everyoneMask or mask) else (cur.everyoneMask and mask.inv()),
                )

                ObjectPermissionsLogic.FIELD_NEXT_OWNER -> cur.copy(
                    nextOwnerMask = if (set) (cur.nextOwnerMask or mask) else (cur.nextOwnerMask and mask.inv()),
                )

                else -> cur
            }
        }
        if (updated != null) {
            objectPropertiesDirty.set(false)
            _objectProperties.value = objectPropertiesBacking.toMap()
        }
    }
}

/**
 * Update an object's default click action (`ObjectClickAction`, Low 95) and optimistically
 * update [SceneStore].
 */
internal fun ViewerSession.updateObjectClickActionImpl(localId: Long, clickAction: Int) {
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(localId = localId)) return
    val normalized = clickAction and 0xFF
    circuit!!.send(Messages.objectClickAction(agentId, sessionId, listOf(localId), normalized))
    scene.updateObjectLocal(localId) { it.copy(clickAction = normalized) }
}

/**
 * Update an object's physical material (`ObjectMaterial`, Low 97) and optimistically
 * update [SceneStore].
 */
internal fun ViewerSession.updateObjectMaterialImpl(localId: Long, material: Int) {
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(localId = localId)) return
    val normalized = material and PhysicalMaterial.MASK
    circuit!!.send(Messages.objectMaterial(agentId, sessionId, listOf(localId), normalized))
    scene.updateObjectLocal(localId) { it.copy(physicalMaterial = normalized) }
}

/**
 * Assign or clear an object's group (`ObjectGroup`, Low 101), optimistically update cached
 * properties, and request refreshed `ObjectProperties` from the simulator.
 */
internal fun ViewerSession.setObjectGroupImpl(localId: Long, groupId: UUID) {
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(localId = localId)) return
    circuit!!.send(Messages.objectGroup(agentId, sessionId, groupId, listOf(localId)))
    val fullId = scene.get(localId)?.fullId
    val assignedGroup = groupId.takeIf { it != Messages.NULL_UUID }
    if (fullId != null) {
        val updated = objectPropertiesBacking.computeIfPresent(fullId) { _, cur ->
            cur.copy(
                groupId = assignedGroup,
                groupMask = if (assignedGroup == null) 0L else cur.groupMask,
            )
        }
        if (updated != null) {
            objectPropertiesDirty.set(false)
            _objectProperties.value = objectPropertiesBacking.toMap()
        }
    }
    requestObjectProperties(localId, fullId)
}

/**
 * Deed an object to [groupId] (`ObjectOwner`, Low 100 with `OwnerID = NULL_UUID` and
 * `GroupID = groupId`), optimistically update ownership state, and request refreshed
 * `ObjectProperties` from the simulator.
 */
internal fun ViewerSession.deedObjectToGroupImpl(localId: Long, groupId: UUID) {
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(localId = localId)) return
    require(groupId != Messages.NULL_UUID) { "Cannot deed object to a null group" }
    circuit!!.send(
        Messages.objectOwner(
            agentId = agentId,
            sessionId = sessionId,
            ownerId = Messages.NULL_UUID,
            groupId = groupId,
            localIds = listOf(localId),
            override = false,
        ),
    )
    val fullId = scene.get(localId)?.fullId
    if (fullId != null) {
        val updated = objectPropertiesBacking.computeIfPresent(fullId) { _, cur ->
            cur.copy(ownerId = null, groupId = groupId)
        }
        if (updated != null) {
            objectPropertiesDirty.set(false)
            _objectProperties.value = objectPropertiesBacking.toMap()
        }
        objectOwnersBacking[fullId] = groupId
        objectOwnersDirty.set(false)
        _objectOwners.value = objectOwnersBacking.toMap()
        groupOwnedObjectsBacking.add(fullId)
        groupOwnedObjectsDirty.set(false)
        _groupOwnedObjects.value = groupOwnedObjectsBacking.toSet()
    }
    requestObjectProperties(localId, fullId)
}

/**
 * Atomically apply a target permission mask for [field] by sending `set = true` for newly
 * enabled bits and `set = false` for newly cleared bits, then refreshing object properties.
 */
internal fun ViewerSession.setObjectPermissionMaskImpl(
    localId: Long,
    field: Int,
    newMask: Long,
    previousMask: Long,
) {
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(localId = localId)) return
    val toSet = newMask and previousMask.inv()
    val toClear = previousMask and newMask.inv()
    if (toSet != 0L) {
        updateObjectPermissions(localId, field, set = true, mask = toSet)
    }
    if (toClear != 0L) {
        updateObjectPermissions(localId, field, set = false, mask = toClear)
    }
    val fullId = scene.get(localId)?.fullId
    if (toSet != 0L || toClear != 0L) {
        requestObjectProperties(localId, fullId)
    }
}

internal fun ViewerSession.updateObjectFlagsImpl(
    localId: Long,
    usePhysics: Boolean,
    isTemporary: Boolean,
    isPhantom: Boolean,
    castShadows: Boolean,
) {
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(localId = localId)) return
    circuit!!.send(Messages.objectFlagUpdate(agentId, sessionId, localId, usePhysics, isTemporary, isPhantom, castShadows))
    scene.updateObjectLocal(localId) { obj ->
        var flags = obj.updateFlags
        flags = if (usePhysics) (flags or 0x00000001L) else (flags and 0x00000001L.inv())
        flags = if (isTemporary) (flags or 0x00000010L) else (flags and 0x00000010L.inv())
        flags = if (isPhantom) (flags or 0x00000400L) else (flags and 0x00000400L.inv())
        flags = if (castShadows) (flags or 0x00800000L) else (flags and 0x00800000L.inv())
        obj.copy(updateFlags = flags)
    }
}

internal fun ViewerSession.updateObjectSaleImpl(localId: Long, saleType: Int, salePrice: Int) {
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(localId = localId)) return
    circuit!!.send(Messages.objectSaleInfo(agentId, sessionId, localId, saleType, salePrice.coerceAtLeast(0)))
    scene.get(localId)?.fullId?.let { oid ->
        val updated = objectPropertiesBacking.computeIfPresent(oid) { _, cur ->
            cur.copy(saleType = saleType, salePrice = salePrice.coerceAtLeast(0))
        }
        if (updated != null) {
            objectPropertiesDirty.set(false)
            _objectProperties.value = objectPropertiesBacking.toMap()
        }
    }
    system(SystemChatReason.UpdatedObjectSaleInfo)
}

internal fun ViewerSession.updateObjectShapeImpl(localId: Long, params: PrimParams) {
    if (scene.get(localId)?.let { PCode.isFoliage(it.pcode) } == true) return
    if (tryLocalPlaceholderObjectEdit(localId) { it.copy(params = params) }) return
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(localId = localId)) return
    circuit!!.send(Messages.objectShape(agentId, sessionId, localId, params))
    scene.updateObjectLocal(localId) { it.copy(params = params) }
}

internal fun ViewerSession.updateObjectTextureEntryImpl(localId: Long, textureEntry: TextureEntry) {
    if (tryLocalPlaceholderObjectEdit(localId) { it.copy(textures = textureEntry) }) return
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(localId = localId)) return
    val mediaUrl = scene.get(localId)?.mediaVersion.orEmpty()
    val wireEntry = localTextures.sanitizeForSimulator(localId, textureEntry)
    circuit!!.send(Messages.objectImage(agentId, sessionId, localId, wireEntry.serialize(), mediaUrl))
    scene.updateObjectLocal(localId) { it.copy(textures = textureEntry) }
}

/**
 * Apply a client-only Local Texture preview to [localId] on [faceIdx] (or all faces when
 * `faceIdx < 0`) strictly inside [scene] without emitting any simulator packet.
 */
internal fun ViewerSession.applyLocalTextureOverrideImpl(
    localId: Long,
    faceIdx: Int,
    localTextureId: UUID,
): Boolean {
    val obj = scene.get(localId) ?: return false
    val te = obj.textures ?: TextureEntry(
        FaceAppearance(Llsd.NIL_UUID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
        emptyMap(),
    )
    val faceCount = obj.resolvedFaceCount().coerceAtLeast(1)
    val updatedTe = if (faceIdx < 0) {
        val origDefault = te.default.textureId
        if (!localTextures.bindFace(localId, -1, localTextureId, origDefault)) return false
        val updatedFaces = HashMap<Int, FaceAppearance>(te.explicitFaces.size)
        for (f in 0 until faceCount) {
            val origFaceId = te.face(f).textureId
            val _ = localTextures.bindFace(localId, f, localTextureId, origFaceId)
        }
        for (idx in te.explicitFaces) {
            updatedFaces[idx] = te.face(idx).copy(textureId = localTextureId)
        }
        TextureEntry(
            default = te.default.copy(textureId = localTextureId),
            faces = updatedFaces,
        )
    } else {
        val curFace = te.face(faceIdx)
        if (!localTextures.bindFace(localId, faceIdx, localTextureId, curFace.textureId)) return false
        te.withFace(faceIdx, curFace.copy(textureId = localTextureId))
    }
    scene.updateObjectLocal(localId) { it.copy(textures = updatedTe) }
    return true
}

/**
 * Revert a client-only Local Texture preview on [localId] ([faceIdx], or all faces when
 * `faceIdx < 0`) back to its original server texture UUID strictly locally.
 */
internal fun ViewerSession.clearLocalTextureOverrideImpl(localId: Long, faceIdx: Int) {
    val obj = scene.get(localId) ?: return
    val te = obj.textures ?: return
    val faceCount = obj.resolvedFaceCount().coerceAtLeast(1)
    if (faceIdx < 0) {
        val origDefault = localTextures.unbindFace(localId, -1)
        val updatedFaces = HashMap<Int, FaceAppearance>(te.explicitFaces.size)
        for (idx in te.explicitFaces) {
            updatedFaces[idx] = te.face(idx)
        }
        for (f in 0 until faceCount) {
            val origFace = localTextures.unbindFace(localId, f)
            if (origFace != null) {
                updatedFaces[f] = te.face(f).copy(textureId = origFace)
            }
        }
        val nextDefault = if (origDefault != null) te.default.copy(textureId = origDefault) else te.default
        scene.updateObjectLocal(localId) { it.copy(textures = TextureEntry(nextDefault, updatedFaces)) }
    } else {
        val origFace = localTextures.unbindFace(localId, faceIdx) ?: return
        val updatedTe = te.withFace(faceIdx, te.face(faceIdx).copy(textureId = origFace))
        scene.updateObjectLocal(localId) { it.copy(textures = updatedTe) }
    }
}

/**
 * Bind a client-only Local Texture preview to one of the user's own Bakes on Mesh channels
 * ([bakedSlot]) without mutating server-baked UUIDs or transmitting any simulator packets.
 */
internal fun ViewerSession.applyLocalBomOverrideImpl(
    bakedSlot: Int,
    localTextureId: UUID,
): Boolean {
    val bound = localTextures.bindBomChannel(bakedSlot, localTextureId)
    if (bound) {
        scene.notifyAppearanceRevision()
    }
    return bound
}

/**
 * Clear a client-only Bakes on Mesh preview override on [bakedSlot] so the user's avatar
 * reverts immediately to the server-baked texture without sending any simulator packets.
 */
internal fun ViewerSession.clearLocalBomOverrideImpl(bakedSlot: Int): Boolean {
    val removed = localTextures.unbindBomChannel(bakedSlot)
    if (removed) {
        scene.notifyAppearanceRevision()
    }
    return removed
}

/**
 * Remove a registered Local Texture and restore all prim faces referencing it back to their
 * original server texture UUIDs locally (no simulator packets sent).
 */
internal fun ViewerSession.removeLocalTextureImpl(localTextureId: UUID) {
    val restores = localTextures.removeTexture(localTextureId)
    val _ = studioLocalAssets?.removeTexture(localTextureId)
    restoreLocalTextureFaces(restores)
}

/** Reconcile session face and BoM bindings after automatic disk eviction from [studioLocalAssets]. */
internal fun ViewerSession.handleStudioLocalTexturesEvictedImpl(evictedIds: Collection<UUID>) {
    if (evictedIds.isEmpty()) return
    for (evictedId in evictedIds) {
        val restores = localTextures.removeTexture(evictedId)
        restoreLocalTextureFaces(restores)
    }
}

/**
 * Trim session-scoped Local Textures under OS memory pressure and restore any affected prim
 * faces back to their original server texture UUIDs locally (no simulator packets sent).
 *
 * Returns the evicted synthetic texture UUIDs so callers can evict GPU allocations.
 */
internal fun ViewerSession.trimLocalTexturesImpl(aggressive: Boolean): List<UUID> {
    val result = localTextures.trimMemory(aggressive = aggressive)
    restoreLocalTextureFaces(result.faceRestores)
    restoreLocalPbrFaces(result.pbrFaceRestores)
    val studioResult = studioLocalAssets?.trimMemory(aggressive = aggressive)
    return if (studioResult == null || studioResult.evictedTextureIds.isEmpty()) {
        result.evictedTextureIds
    } else {
        (result.evictedTextureIds + studioResult.evictedTextureIds).distinct()
    }
}

/**
 * Apply a client-only Local PBR Material preview to [localId] on [faceIdx] (or all faces when
 * `faceIdx < 0`) strictly inside [scene] without emitting any simulator packet.
 */
internal fun ViewerSession.applyLocalPbrMaterialOverrideImpl(
    localId: Long,
    faceIdx: Int,
    localMaterialId: UUID,
): Boolean {
    val obj = scene.get(localId) ?: return false
    if (localTextures.getPbrMaterial(localMaterialId) == null) return false
    val faceCount = obj.resolvedFaceCount().coerceAtLeast(1)
    val targetFaces = if (faceIdx < 0) (0 until faceCount).toList() else listOf(faceIdx)
    val existingOverrides = scene.overridesFor(localId)
    val currentIds = obj.materialIds
    val neededSize = maxOf(currentIds.size, (targetFaces.maxOrNull() ?: 0) + 1)
    val updatedIds = MutableList(neededSize) { idx ->
        currentIds.getOrNull(idx) ?: Llsd.NIL_UUID
    }
    var boundAny = false
    for (f in targetFaces) {
        val origId = currentIds.getOrNull(f)?.takeUnless { it == Llsd.NIL_UUID }
        val origOverride = existingOverrides?.get(f)
        if (localTextures.bindPbrFace(localId, f, localMaterialId, origId, origOverride)) {
            updatedIds[f] = localMaterialId
            scene.setLocalFaceOverride(localId, f, null)
            boundAny = true
        }
    }
    if (!boundAny) return false
    scene.updateObjectLocal(localId) { it.copy(materialIds = updatedIds) }
    return true
}

/**
 * Revert a client-only Local PBR Material preview on [localId] ([faceIdx], or all faces when
 * `faceIdx < 0`) back to its original server material UUID and override strictly locally.
 */
internal fun ViewerSession.clearLocalPbrMaterialOverrideImpl(localId: Long, faceIdx: Int) {
    val obj = scene.get(localId) ?: return
    val faceCount = obj.resolvedFaceCount().coerceAtLeast(1)
    val targetFaces = if (faceIdx < 0) (0 until faceCount).toList() else listOf(faceIdx)
    val restores = ArrayList<app.linkpoint.core.image.LocalPbrFaceRestore>()
    for (f in targetFaces) {
        localTextures.unbindPbrFace(localId, f)?.let { val _ = restores.add(it) }
    }
    restoreLocalPbrFaces(restores)
}

/**
 * Remove a registered Local PBR Material and its component textures, restoring all prim faces
 * referencing it back to their original server PBR materials locally (zero simulator traffic).
 * Returns the removed synthetic texture UUIDs for GPU eviction.
 */
internal fun ViewerSession.removeLocalPbrMaterialImpl(localMaterialId: UUID): List<UUID> {
    val (removedTexIds, restores) = localTextures.removePbrMaterial(localMaterialId)
    restoreLocalPbrFaces(restores)
    return removedTexIds
}

/**
 * Promote [localMaterialId] to a confirmed [serverMaterialAssetId], removing the local entry
 * and restoring/returning the bound faces so the caller can commit the real server material.
 */
internal fun ViewerSession.promoteLocalPbrMaterialToServerAssetImpl(
    localMaterialId: UUID,
    serverMaterialAssetId: UUID,
): Pair<List<UUID>, List<app.linkpoint.core.image.LocalPbrFacePromotion>> = run {
    localTextures.promotePbrMaterial(localMaterialId, serverMaterialAssetId)
}

internal fun ViewerSession.restoreLocalPbrFaces(restores: List<app.linkpoint.core.image.LocalPbrFaceRestore>) {
    if (restores.isEmpty()) return
    val byObject = restores.groupBy { it.localId }
    for ((objLocalId, faceRestores) in byObject) {
        val obj = scene.get(objLocalId) ?: continue
        val currentIds = obj.materialIds
        val maxFace = faceRestores.maxOf { it.faceIndex }
        val updatedIds = MutableList(maxOf(currentIds.size, maxFace + 1)) { idx ->
            currentIds.getOrNull(idx) ?: Llsd.NIL_UUID
        }
        for (restore in faceRestores) {
            if (restore.faceIndex >= 0) {
                updatedIds[restore.faceIndex] = restore.originalServerMaterialId ?: Llsd.NIL_UUID
                scene.setLocalFaceOverride(objLocalId, restore.faceIndex, restore.originalServerOverride)
            }
        }
        val trimmed = updatedIds.dropLastWhile { it == Llsd.NIL_UUID }
        scene.updateObjectLocal(objLocalId) { it.copy(materialIds = trimmed) }
    }
}

internal fun ViewerSession.restoreLocalTextureFaces(restores: List<app.linkpoint.core.image.LocalTextureFaceRestore>) {
    if (restores.isEmpty()) return
    val byObject = restores.groupBy { it.localId }
    for ((objLocalId, faceRestores) in byObject) {
        val obj = scene.get(objLocalId) ?: continue
        val te = obj.textures ?: continue
        var nextDefault = te.default
        val updatedFaces = HashMap<Int, FaceAppearance>(te.explicitFaces.size)
        for (idx in te.explicitFaces) {
            updatedFaces[idx] = te.face(idx)
        }
        for (restore in faceRestores) {
            if (restore.faceIndex < 0) {
                nextDefault = nextDefault.copy(textureId = restore.originalServerTextureId)
            } else {
                updatedFaces[restore.faceIndex] = te.face(restore.faceIndex).copy(textureId = restore.originalServerTextureId)
            }
        }
        scene.updateObjectLocal(objLocalId) { it.copy(textures = TextureEntry(nextDefault, updatedFaces)) }
    }
}

/**
 * Replace all active overrides of [localTextureId] with a newly uploaded [serverAssetId],
 * sending real `ObjectImage` updates to the simulator for each affected prim.
 */
internal fun ViewerSession.promoteLocalTextureToServerAssetImpl(
    localTextureId: UUID,
    serverAssetId: UUID,
): PromotionDispatchStatus {
    val promotions = localTextures.promoteTexture(localTextureId, serverAssetId)
    if (promotions.isEmpty()) return PromotionDispatchStatus.of(boundPrims = 0, dispatchedPrims = 0)
    val byObject = promotions.groupBy { it.localId }
    var dispatchedObjects = 0
    for ((objLocalId, facePromotions) in byObject) {
        val obj = scene.get(objLocalId) ?: continue
        val te = obj.textures ?: TextureEntry(
            FaceAppearance(Llsd.NIL_UUID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            emptyMap(),
        )
        var nextDefault = te.default
        val updatedFaces = HashMap<Int, FaceAppearance>(te.explicitFaces.size)
        for (idx in te.explicitFaces) {
            updatedFaces[idx] = te.face(idx)
        }
        for (promotion in facePromotions) {
            if (promotion.faceIndex < 0) {
                nextDefault = nextDefault.copy(textureId = serverAssetId)
            } else {
                updatedFaces[promotion.faceIndex] = te.face(promotion.faceIndex).copy(textureId = serverAssetId)
            }
        }
        val updatedTe = TextureEntry(default = nextDefault, faces = updatedFaces)
        if (_state.value == ConnectionState.CONNECTED && circuit != null) {
            updateObjectTextureEntry(objLocalId, updatedTe)
            dispatchedObjects += 1
        } else {
            // Local-only preview update: not dispatched to the simulator, so it
            // must not count toward a promoted-on-the-grid claim.
            scene.updateObjectLocal(objLocalId) { it.copy(textures = updatedTe) }
        }
    }
    return PromotionDispatchStatus.of(
        boundPrims = byObject.size,
        dispatchedPrims = dispatchedObjects,
    )
}

private fun ViewerSession.sendObjectExtraParam(localId: Long, paramType: Int, inUse: Boolean, data: ByteArray): Boolean {
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(localId = localId)) return false
    circuit!!.send(Messages.objectExtraParams(agentId, sessionId, localId, paramType, inUse, data))
    return true
}

/** Enable, update, or clear an object's point light (`ObjectExtraParams`, `PARAMS_LIGHT = 0x20`). */
internal fun ViewerSession.updateObjectLightImpl(localId: Long, params: LightParams?) {
    if (!sendObjectExtraParam(localId, PARAMS_LIGHT, params != null, params?.encode() ?: ByteArray(0))) return
    scene.updateObjectLocal(localId) { it.copy(light = params) }
}

/** Enable, update, or clear an object's light projector (`ObjectExtraParams`, `PARAMS_LIGHT_IMAGE = 0x40`). */
internal fun ViewerSession.updateObjectLightImageImpl(localId: Long, params: LightImageParams?) {
    val active = params?.takeIf { it.isSpotlight }
    if (!sendObjectExtraParam(localId, PARAMS_LIGHT_IMAGE, active != null, active?.encode() ?: ByteArray(0))) return
    scene.updateObjectLocal(localId) { it.copy(lightImage = active) }
}

/** Enable, update, or clear an object's sculpted prim parameters (`ObjectExtraParams`, `PARAMS_SCULPT = 0x30`). */
internal fun ViewerSession.updateObjectSculptImpl(localId: Long, sculpt: SculptInfo?) {
    if (isBlockedLocalMeshSculpt(localId, sculpt)) return
    if (sculpt != null && sculpt.kind == SculptKind.MESH) return
    val active = sculpt?.takeIf {
        it.kind == SculptKind.SCULPT &&
            (it.assetId.mostSignificantBits != 0L || it.assetId.leastSignificantBits != 0L)
    }
    if (!sendObjectExtraParam(localId, SculptInfo.EXTRA_PARAM_SCULPT, active != null, active?.encode() ?: ByteArray(0))) return
    scene.updateObjectLocal(localId) { it.copy(sculpt = active) }
}

/** Enable, update, or clear an object's flexible path (`ObjectExtraParams`, `PARAMS_FLEXIBLE = 0x10`). */
internal fun ViewerSession.updateObjectFlexibleImpl(localId: Long, params: FlexibleParams?) {
    if (!sendObjectExtraParam(localId, FlexibleParams.EXTRA_PARAM_FLEXIBLE, params != null, params?.encode() ?: ByteArray(0))) return
    scene.updateObjectLocal(localId) { it.copy(hasFlexible = params != null, flexible = params) }
}

/** Enable, update, or clear an object's PBR reflection probe (`ObjectExtraParams`, `PARAMS_REFLECTION_PROBE = 0x90`). */
internal fun ViewerSession.updateObjectReflectionProbeImpl(localId: Long, params: ReflectionProbeParams?) {
    if (!sendObjectExtraParam(localId, PARAMS_REFLECTION_PROBE, params != null, params?.encode() ?: ByteArray(0))) return
    scene.updateObjectLocal(localId) { it.copy(reflectionProbe = params) }
}

/** Enable or disable Animated Mesh on an object (`ObjectExtraParams`, `PARAMS_EXTENDED_MESH = 0x70`). */
internal fun ViewerSession.updateObjectAnimeshImpl(localId: Long, enabled: Boolean) {
    val payload = if (enabled) ExtendedMeshFlags.encode(true) else ByteArray(0)
    if (!sendObjectExtraParam(localId, ExtendedMeshFlags.EXTRA_PARAM_EXTENDED_MESH, enabled, payload)) return
    scene.updateObjectLocal(localId) { it.copy(isAnimesh = enabled) }
}

internal object ViewerSessionBuildStudioHandler {
    internal const val POST_REZ_PERMISSIONS_TIMEOUT_MS: Long = 10_000L
    internal const val POST_REZ_MATCH_RADIUS_METERS: Float = 8.0f
    internal const val MAX_PENDING_POST_REZ_ENTRIES: Int = 32
    internal const val MAX_APPLIED_POST_REZ_IDS: Int = 256
    internal const val DEFAULT_OBJECT_COST_BATCH_CHUNK_SIZE: Int = 48
    internal const val MAX_OBJECT_COST_BATCH_CHUNK_SIZE: Int = 64
    internal const val DEFAULT_OBJECT_COST_BATCH_CONCURRENCY: Int = 2
    internal const val MAX_OBJECT_COST_BATCH_CONCURRENCY: Int = 4
    internal const val DEFAULT_OBJECT_COST_BATCH_DELAY_MS: Long = 50L
}
