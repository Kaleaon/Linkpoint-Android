package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.FT_LANDMARK
import app.linkpoint.core.ViewerSession.Companion.TASK_INVENTORY_REFRESH_DELAY_MS
import app.linkpoint.core.image.PromotionDispatchStatus
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.inventory.ParsedNotecard
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.lsl.InventoryLslIncludeResolver
import app.linkpoint.core.lsl.LslPreprocessor
import app.linkpoint.core.lsl.LslPreprocessorConfig
import app.linkpoint.core.lsl.LslPreprocessorContext
import app.linkpoint.core.lsl.LslPreprocessorResult
import app.linkpoint.core.model.*
import app.linkpoint.core.model.ScriptLanguage
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.ExtendedMeshFlags
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.LocalMeshEntry
import app.linkpoint.core.scene.LocalMeshObjectRestore
import app.linkpoint.core.scene.LocalMeshRegistry
import app.linkpoint.core.scene.MeshLodLevelOption
import app.linkpoint.core.scene.MeshLodSourceMode
import app.linkpoint.core.scene.MeshLodTier
import app.linkpoint.core.scene.MeshUploadEncoder
import app.linkpoint.core.scene.ObjectCostData
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PARAMS_LIGHT
import app.linkpoint.core.scene.PARAMS_LIGHT_IMAGE
import app.linkpoint.core.scene.PARAMS_REFLECTION_PROBE
import app.linkpoint.core.scene.PARAMS_SCULPT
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
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.put
import java.util.UUID

internal class ViewerSessionBuildStudioHandler(
    private val session: ViewerSession,
) {
    private data class PendingPostRezPermissions(
        val circuit: Circuit,
        val rezTarget: Vec3,
        val preset: PrimPreset,
        val permissions: CategoryDefaultPermissions,
        val knownLocalIds: Set<Long>,
        val createdAtMs: Long,
    )

    private val pendingPostRezLock = Any()
    private val pendingPostRezPermissions = ArrayDeque<PendingPostRezPermissions>()
    private val appliedPostRezLocalIds = HashSet<Long>()

    internal fun clearPendingPostRezPermissions() {
        synchronized(pendingPostRezLock) {
            pendingPostRezPermissions.clear()
            appliedPostRezLocalIds.clear()
        }
    }

    /**
     * Match newly arrived root prims from `ObjectUpdate` against pending [rezPrim] requests,
     * expire stale entries past [POST_REZ_PERMISSIONS_TIMEOUT_MS], and send `ObjectPermissions`
     * with the saved [CreationPermissionCategory.OBJECTS] defaults.
     */
    internal fun onSceneObjectsUpdated() {
        val activeCircuit = session.circuit ?: return
        if (session._state.value != ConnectionState.CONNECTED) return
        val nowMs = session.monotonicClock()
        val matched = ArrayList<Pair<Long, CategoryDefaultPermissions>>()

        synchronized(pendingPostRezLock) {
            if (pendingPostRezPermissions.isEmpty()) return
            // Drop expired or stale-circuit entries cleanly without touching unrelated objects.
            val iter = pendingPostRezPermissions.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                if (entry.circuit !== activeCircuit || nowMs - entry.createdAtMs > POST_REZ_PERMISSIONS_TIMEOUT_MS) {
                    iter.remove()
                }
            }
            if (pendingPostRezPermissions.isEmpty()) {
                appliedPostRezLocalIds.clear()
                return
            }

            val claimedThisPass = HashSet<Long>()
            val matchIter = pendingPostRezPermissions.iterator()
            while (matchIter.hasNext()) {
                val entry = matchIter.next()
                val localId = findNewlyRezzedPrimLocalId(entry, claimedThisPass)
                if (localId != null) {
                    val _ = claimedThisPass.add(localId)
                    val _ = appliedPostRezLocalIds.add(localId)
                    val _ = matched.add(localId to entry.permissions)
                    matchIter.remove()
                }
            }
            if (appliedPostRezLocalIds.size > MAX_APPLIED_POST_REZ_IDS) {
                appliedPostRezLocalIds.clear()
            }
        }

        for ((localId, perms) in matched) {
            applyPostRezDefaultPermissions(localId, perms)
        }
    }

    private fun findNewlyRezzedPrimLocalId(
        entry: PendingPostRezPermissions,
        claimedThisPass: Set<Long>,
    ): Long? {
        val maxDistSq = POST_REZ_MATCH_RADIUS_METERS * POST_REZ_MATCH_RADIUS_METERS
        var bestCreateSelectedId: Long? = null
        var bestCreateSelectedDistSq = Float.POSITIVE_INFINITY
        var bestShapeMatchId: Long? = null
        var bestShapeMatchDistSq = Float.POSITIVE_INFINITY

        session.scene.forEachObject { obj ->
            if (
                obj.pcode != PCode.PRIM ||
                obj.parentId != 0L ||
                obj.attachmentPoint != 0 ||
                obj.localId in entry.knownLocalIds ||
                obj.localId in appliedPostRezLocalIds ||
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

    private fun applyPostRezDefaultPermissions(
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
    fun rezPrim(preset: PrimPreset, addFlags: Long): Vec3? {
        with(session) {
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
                synchronized(pendingPostRezLock) {
                    while (pendingPostRezPermissions.size >= MAX_PENDING_POST_REZ_ENTRIES) {
                        val _ = pendingPostRezPermissions.removeFirst()
                    }
                    pendingPostRezPermissions.addLast(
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
            system("Rezzed ${preset.label}")
            return rezTarget
        }
    }

    fun duplicateObject(localId: Long, offset: Vec3 = Vec3(0.5f, 0f, 0f)): Boolean {
        with(session) {
            requireConnected()
            if (!rlva.canRez()) {
                _notices.tryEmit(
                    ViewerNotice.Error(
                        "Rezzing objects is blocked by RLVa restrictions.",
                        typedReason = SessionNoticeReason.RlvaRezRestricted,
                    ),
                )
                return false
            }
            val activeGroup = _activeGroupId.value ?: UUID(0, 0)
            circuit!!.send(Messages.objectDuplicate(agentId, sessionId, listOf(localId), offset, groupId = activeGroup))
            system("Duplicated object #$localId")
            return true
        }
    }

    /** Link two or more prims into a single linkset (`ObjectLink`, Low 115). The first ID becomes the root prim. */
    fun linkObjects(localIds: List<Long>) {
        with(session) {
            requireConnected()
            if (localIds.size < 2) return
            circuit!!.send(Messages.objectLink(agentId, sessionId, localIds))
            system("Linked ${localIds.size} object(s) (root #${localIds.first()})")
        }
    }

    fun delinkObjects(localIds: List<Long>) {
        with(session) {
            requireConnected()
            if (localIds.isEmpty()) return
            circuit!!.send(Messages.objectDelink(agentId, sessionId, localIds))
            system("Delinked ${localIds.size} object(s)")
        }
    }

    /** Update a permission field on an in-world object (`ObjectPermissions`, Low 105). */
    fun updateObjectPermissions(
        localId: Long,
        field: Int,
        set: Boolean,
        mask: Long,
        override: Boolean = false,
    ) {
        with(session) {
            requireConnected()
            if (mask == 0L) return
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
    }

    /**
     * Update an object's default click action (`ObjectClickAction`, Low 95) and optimistically
     * update [SceneStore].
     */
    fun updateObjectClickAction(localId: Long, clickAction: Int) {
        with(session) {
            requireConnected()
            val normalized = clickAction and 0xFF
            circuit!!.send(Messages.objectClickAction(agentId, sessionId, listOf(localId), normalized))
            scene.updateObjectLocal(localId) { it.copy(clickAction = normalized) }
        }
    }

    /**
     * Update an object's physical material (`ObjectMaterial`, Low 97) and optimistically
     * update [SceneStore].
     */
    fun updateObjectMaterial(localId: Long, material: Int) {
        with(session) {
            requireConnected()
            val normalized = material and PhysicalMaterial.MASK
            circuit!!.send(Messages.objectMaterial(agentId, sessionId, listOf(localId), normalized))
            scene.updateObjectLocal(localId) { it.copy(physicalMaterial = normalized) }
        }
    }

    /**
     * Assign or clear an object's group (`ObjectGroup`, Low 101), optimistically update cached
     * properties, and request refreshed `ObjectProperties` from the simulator.
     */
    fun setObjectGroup(localId: Long, groupId: UUID) {
        with(session) {
            requireConnected()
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
    }

    /**
     * Deed an object to [groupId] (`ObjectOwner`, Low 100 with `OwnerID = NULL_UUID` and
     * `GroupID = groupId`), optimistically update ownership state, and request refreshed
     * `ObjectProperties` from the simulator.
     */
    fun deedObjectToGroup(localId: Long, groupId: UUID) {
        with(session) {
            requireConnected()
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
    }

    /**
     * Atomically apply a target permission mask for [field] by sending `set = true` for newly
     * enabled bits and `set = false` for newly cleared bits, then refreshing object properties.
     */
    fun setObjectPermissionMask(
        localId: Long,
        field: Int,
        newMask: Long,
        previousMask: Long,
    ) {
        with(session) {
            requireConnected()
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
    }

    fun updateObjectFlags(
        localId: Long,
        usePhysics: Boolean,
        isTemporary: Boolean,
        isPhantom: Boolean,
        castShadows: Boolean,
    ) {
        with(session) {
            requireConnected()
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
    }

    fun updateObjectSale(localId: Long, saleType: Int, salePrice: Int) {
        with(session) {
            requireConnected()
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
            system("Updated object sale info")
        }
    }

    fun updateObjectShape(localId: Long, params: PrimParams) {
        with(session) {
            if (LocalMeshRegistry.isPlaceholderLocalId(localId)) {
                scene.updateObjectLocal(localId) { it.copy(params = params) }
                return
            }
            requireConnected()
            circuit!!.send(Messages.objectShape(agentId, sessionId, localId, params))
            scene.updateObjectLocal(localId) { it.copy(params = params) }
        }
    }

    fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry) {
        with(session) {
            if (LocalMeshRegistry.isPlaceholderLocalId(localId)) {
                scene.updateObjectLocal(localId) { it.copy(textures = textureEntry) }
                return
            }
            requireConnected()
            val mediaUrl = scene.get(localId)?.mediaVersion.orEmpty()
            val wireEntry = localTextures.sanitizeForSimulator(localId, textureEntry)
            circuit!!.send(Messages.objectImage(agentId, sessionId, localId, wireEntry.serialize(), mediaUrl))
            scene.updateObjectLocal(localId) { it.copy(textures = textureEntry) }
        }
    }

    /**
     * Apply a client-only Local Texture preview to [localId] on [faceIdx] (or all faces when
     * `faceIdx < 0`) strictly inside [scene] without emitting any simulator packet.
     */
    fun applyLocalTextureOverride(
        localId: Long,
        faceIdx: Int,
        localTextureId: UUID,
    ): Boolean {
        with(session) {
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
    }

    /**
     * Revert a client-only Local Texture preview on [localId] ([faceIdx], or all faces when
     * `faceIdx < 0`) back to its original server texture UUID strictly locally.
     */
    fun clearLocalTextureOverride(localId: Long, faceIdx: Int) {
        with(session) {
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
    }

    /**
     * Bind a client-only Local Texture preview to one of the user's own Bakes on Mesh channels
     * ([bakedSlot]) without mutating server-baked UUIDs or transmitting any simulator packets.
     */
    fun applyLocalBomOverride(
        bakedSlot: Int,
        localTextureId: UUID,
    ): Boolean {
        with(session) {
            val bound = localTextures.bindBomChannel(bakedSlot, localTextureId)
            if (bound) {
                scene.notifyAppearanceRevision()
            }
            return bound
        }
    }

    /**
     * Clear a client-only Bakes on Mesh preview override on [bakedSlot] so the user's avatar
     * reverts immediately to the server-baked texture without sending any simulator packets.
     */
    fun clearLocalBomOverride(bakedSlot: Int): Boolean {
        with(session) {
            val removed = localTextures.unbindBomChannel(bakedSlot)
            if (removed) {
                scene.notifyAppearanceRevision()
            }
            return removed
        }
    }

    /**
     * Remove a registered Local Texture and restore all prim faces referencing it back to their
     * original server texture UUIDs locally (no simulator packets sent).
     */
    fun removeLocalTexture(localTextureId: UUID) {
        with(session) {
            val restores = localTextures.removeTexture(localTextureId)
            val _ = studioLocalAssets?.removeTexture(localTextureId)
            restoreLocalTextureFaces(restores)
        }
    }

    /**
     * Apply a client-only Local Mesh preview ([localMeshId]) onto live prim or worn attachment
     * [localId] strictly inside [SceneStore] without transmitting any simulator packet.
     */
    fun applyLocalMeshOverride(
        localId: Long,
        localMeshId: UUID,
    ): Boolean {
        with(session) {
            if (!LocalMeshRegistry.isLocalMeshId(localMeshId)) return false
            val obj = scene.get(localId) ?: return false
            if (localMeshes.get(localMeshId) == null) return false
            val isPlaceholder = LocalMeshRegistry.isPlaceholderLocalId(localId)
            val bound = localMeshes.bindObject(
                localId = localId,
                localMeshId = localMeshId,
                originalSculpt = obj.sculpt,
                originalScale = obj.scale,
                isPlaceholder = isPlaceholder,
            )
            if (!bound) return false
            scene.updateObjectLocal(localId) {
                it.copy(sculpt = SculptInfo(localMeshId, LocalMeshRegistry.SCULPT_TYPE_MESH))
            }
            return true
        }
    }

    /**
     * Revert a client-only Local Mesh preview on [localId] back to its original server [SculptInfo]
     * (or remove it if it is a client-only placeholder) strictly locally without sending packets.
     */
    fun clearLocalMeshOverride(localId: Long): Boolean {
        with(session) {
            val restore = localMeshes.unbindObject(localId) ?: return false
            restoreLocalMeshObjects(listOf(restore))
            return true
        }
    }

    /**
     * Re-parse and re-encode an existing registered Local Mesh ([localMeshId]) in place (preserving
     * its synthetic UUID and all live object bindings), updating [SceneStore] revisions for bound
     * prims and attachments so the renderer rebuilds geometry with zero stale cache artifacts.
     */
    fun reloadLocalMesh(
        localMeshId: UUID,
        sourceBytes: ByteArray? = null,
        customLodModels: Map<MeshLodTier, Pair<String, MeshUploadEncoder.ParsedModel>>? = null,
        lastModifiedMs: Long? = null,
        sourceFileName: String? = null,
        sourceUri: String? = null,
        expectedContentVersion: Long? = null,
    ): Pair<LocalMeshEntry, List<UUID>>? {
        with(session) {
            val existing = localMeshes.get(localMeshId) ?: return null
            if (expectedContentVersion != null && existing.contentVersion != expectedContentVersion) return null
            require(sourceFileName == null || sourceBytes != null) { "A new source identity requires source bytes" }
            val effectiveBytes = sourceBytes ?: existing.sourceBytes
            val effectiveFileName = sourceFileName ?: existing.sourceFileName
            val parsed = MeshUploadEncoder.parseModel(effectiveBytes, effectiveFileName)
            MeshUploadEncoder.validateModelGeometry(parsed, label = existing.displayName)
            var options = existing.uploadOptions.copy(
                includeSkinWeights = parsed.isRigged,
                skin = parsed.skin,
            )
            val customNames = LinkedHashMap(existing.lodCustomFileNames)
            if (customLodModels != null) {
                for ((tier, pair) in customLodModels) {
                    val (lodFileName, lodModel) = pair
                    options = options.withLodOption(
                        tier,
                        MeshLodLevelOption(
                            mode = MeshLodSourceMode.LOAD_FROM_FILE,
                            customModel = lodModel,
                            customFileName = lodFileName,
                        ),
                    )
                    customNames[tier] = lodFileName
                }
            }
            if (MeshLodTier.HIGH in customNames && sourceBytes != null) {
                options = options.withLodOption(
                    MeshLodTier.HIGH,
                    MeshLodLevelOption(
                        mode = MeshLodSourceMode.LOAD_FROM_FILE,
                        customModel = parsed,
                        customFileName = effectiveFileName,
                    ),
                )
                customNames[MeshLodTier.HIGH] = effectiveFileName
            }
            val pkg = MeshUploadEncoder.encodeMultiLodPackage(parsed, options)
            val decodedLods = MeshUploadEncoder.decodeAllLods(pkg.llMeshBytes)
            val lodTriangles = mapOf(
                MeshLodTier.HIGH to pkg.highTriangles,
                MeshLodTier.MEDIUM to pkg.mediumTriangles,
                MeshLodTier.LOW to pkg.lowTriangles,
                MeshLodTier.LOWEST to pkg.lowestTriangles,
            )
            val updatedPair = localMeshes.updateInPlace(
                localMeshId = localMeshId,
                sourceBytes = effectiveBytes,
                decodedLods = decodedLods,
                lodTriangleCounts = lodTriangles,
                lodCustomFileNames = customNames,
                uploadOptions = options,
                isRigged = parsed.isRigged,
                jointCount = parsed.skin?.jointNames?.size ?: 0,
                unknownJointCount = parsed.skin?.unknownJoints?.size ?: 0,
                boundsSize = pkg.boundsSize,
                lastModifiedMs = lastModifiedMs,
                sourceFileName = sourceFileName,
                sourceUri = sourceUri,
                expectedContentVersion = existing.contentVersion,
            ) ?: return null
            for (binding in localMeshes.bindingsForMesh(localMeshId)) {
                scene.updateObjectLocal(binding.localId) {
                    it.copy(sculpt = SculptInfo(localMeshId, LocalMeshRegistry.SCULPT_TYPE_MESH))
                }
            }
            return updatedPair
        }
    }

    /**
     * Rez a strictly client-only placeholder mesh prim 2 meters in front of the avatar displaying
     * [localMeshId] without transmitting `ObjectAdd` or any other simulator packet.
     */
    fun rezLocalMeshPlaceholder(localMeshId: UUID): Long? {
        with(session) {
            if (!LocalMeshRegistry.isLocalMeshId(localMeshId)) return null
            val entry = localMeshes.get(localMeshId) ?: return null
            val p = _agentPosition.value
            val ox = p?.x ?: 128f
            val oy = p?.y ?: 128f
            val oz = p?.z ?: 30f
            val dx = kotlin.math.cos(bodyYaw) * 2.0f
            val dy = kotlin.math.sin(bodyYaw) * 2.0f
            val targetPos = Vec3(ox + dx, oy + dy, oz)
            val sx = entry.boundsSize.getOrElse(0) { 1f }.coerceIn(0.05f, 10f)
            val sy = entry.boundsSize.getOrElse(1) { 1f }.coerceIn(0.05f, 10f)
            val sz = entry.boundsSize.getOrElse(2) { 1f }.coerceIn(0.05f, 10f)
            val placeholderId = localMeshes.nextPlaceholderLocalId()
            val placeholderObj = SimObject(
                localId = placeholderId,
                fullId = localMeshId,
                pcode = PCode.PRIM,
                position = targetPos,
                scale = Vec3(sx, sy, sz),
                sculpt = SculptInfo(localMeshId, LocalMeshRegistry.SCULPT_TYPE_MESH),
            )
            scene.putObjectLocal(placeholderObj)
            val bound = localMeshes.bindObject(
                localId = placeholderId,
                localMeshId = localMeshId,
                originalSculpt = null,
                originalScale = placeholderObj.scale,
                isPlaceholder = true,
            )
            if (!bound) {
                val _ = scene.removeObjectLocal(placeholderId)
                return null
            }
            return placeholderId
        }
    }

    /** Remove a registered Local Mesh and restore/remove all bound live objects locally. */
    fun removeLocalMesh(localMeshId: UUID): List<LocalMeshObjectRestore> {
        with(session) {
            val restores = localMeshes.removeMesh(localMeshId)
            restoreLocalMeshObjects(restores)
            return restores
        }
    }

    /** Restore bound objects back to their original server [SculptInfo] or remove local placeholders. */
    internal fun restoreLocalMeshObjects(restores: List<LocalMeshObjectRestore>) {
        with(session) {
            for (restore in restores) {
                if (restore.isPlaceholder || LocalMeshRegistry.isPlaceholderLocalId(restore.localId)) {
                    val _ = scene.removeObjectLocal(restore.localId)
                } else {
                    scene.updateObjectLocal(restore.localId) { obj ->
                        obj.copy(
                            sculpt = restore.originalSculpt,
                            scale = restore.originalScale ?: obj.scale,
                        )
                    }
                }
            }
        }
    }

    /** Clear all active local mesh bindings (restoring bound objects and removing placeholders). */
    fun clearLocalMeshBindings(): Set<UUID> {
        with(session) {
            val activeIds = localMeshes.activeBindings.value.map { it.localMeshId }.toSet()
            val restores = localMeshes.clearObjectBindings()
            restoreLocalMeshObjects(restores)
            return activeIds
        }
    }

    /** Clear all session-scoped Local Meshes and bindings (e.g. on logout or grid switch). */
    fun clearLocalMeshes(): Set<UUID> {
        with(session) {
            val result = localMeshes.clear()
            restoreLocalMeshObjects(result.objectRestores)
            return result.evictedMeshIds.toSet()
        }
    }

    /**
     * Reconcile session face and Bakes on Mesh bindings after automatic disk eviction permanently
     * deletes persisted studio local textures from [studioLocalAssets].
     *
     * Restores affected prim faces back to their original server texture UUIDs locally and
     * notifies appearance revision if any BoM bindings were cleared, without re-entering
     * [StudioLocalAssetStore.removeTexture].
     */
    fun handleStudioLocalTexturesEvicted(evictedIds: Collection<UUID>) {
        with(session) {
            if (evictedIds.isEmpty()) return
            for (evictedId in evictedIds) {
                val restores = localTextures.removeTexture(evictedId)
                restoreLocalTextureFaces(restores)
            }
        }
    }

    /**
     * Trim session-scoped Local Textures under OS memory pressure and restore any affected prim
     * faces back to their original server texture UUIDs locally (no simulator packets sent).
     *
     * Returns the evicted synthetic texture UUIDs so callers can evict GPU allocations.
     */
    fun trimLocalTextures(aggressive: Boolean): List<UUID> {
        with(session) {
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
    }

    /**
     * Apply a client-only Local PBR Material preview to [localId] on [faceIdx] (or all faces when
     * `faceIdx < 0`) strictly inside [scene] without emitting any simulator packet.
     */
    fun applyLocalPbrMaterialOverride(
        localId: Long,
        faceIdx: Int,
        localMaterialId: UUID,
    ): Boolean {
        with(session) {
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
    }

    /**
     * Revert a client-only Local PBR Material preview on [localId] ([faceIdx], or all faces when
     * `faceIdx < 0`) back to its original server material UUID and override strictly locally.
     */
    fun clearLocalPbrMaterialOverride(localId: Long, faceIdx: Int) {
        with(session) {
            val obj = scene.get(localId) ?: return
            val faceCount = obj.resolvedFaceCount().coerceAtLeast(1)
            val targetFaces = if (faceIdx < 0) (0 until faceCount).toList() else listOf(faceIdx)
            val restores = ArrayList<app.linkpoint.core.image.LocalPbrFaceRestore>()
            for (f in targetFaces) {
                localTextures.unbindPbrFace(localId, f)?.let { val _ = restores.add(it) }
            }
            restoreLocalPbrFaces(restores)
        }
    }

    /**
     * Remove a registered Local PBR Material and its component textures, restoring all prim faces
     * referencing it back to their original server PBR materials locally (zero simulator traffic).
     * Returns the removed synthetic texture UUIDs for GPU eviction.
     */
    fun removeLocalPbrMaterial(localMaterialId: UUID): List<UUID> {
        with(session) {
            val (removedTexIds, restores) = localTextures.removePbrMaterial(localMaterialId)
            restoreLocalPbrFaces(restores)
            return removedTexIds
        }
    }

    /**
     * Promote [localMaterialId] to a confirmed [serverMaterialAssetId], removing the local entry
     * and restoring/returning the bound faces so the caller can commit the real server material.
     */
    fun promoteLocalPbrMaterialToServerAsset(
        localMaterialId: UUID,
        serverMaterialAssetId: UUID,
    ): Pair<List<UUID>, List<app.linkpoint.core.image.LocalPbrFacePromotion>> = with(session) {
        localTextures.promotePbrMaterial(localMaterialId, serverMaterialAssetId)
    }

    fun restoreLocalPbrFaces(restores: List<app.linkpoint.core.image.LocalPbrFaceRestore>) {
        with(session) {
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
    }

    fun restoreLocalTextureFaces(restores: List<app.linkpoint.core.image.LocalTextureFaceRestore>) {
        with(session) {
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
    }

    /**
     * Replace all active overrides of [localTextureId] with a newly uploaded [serverAssetId],
     * sending real `ObjectImage` updates to the simulator for each affected prim.
     */
    fun promoteLocalTextureToServerAsset(
        localTextureId: UUID,
        serverAssetId: UUID,
    ): PromotionDispatchStatus {
        with(session) {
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
    }

    /**
     * Enable, update, or clear an object's point light (`ObjectExtraParams`, Low 99,
     * `PARAMS_LIGHT = 0x20`) and optimistically update [SceneStore].
     */
    fun updateObjectLight(localId: Long, params: LightParams?) {
        with(session) {
            requireConnected()
            val payload = params?.encode() ?: ByteArray(0)
            circuit!!.send(
                Messages.objectExtraParams(
                    agentId = agentId,
                    sessionId = sessionId,
                    localId = localId,
                    paramType = PARAMS_LIGHT,
                    paramInUse = params != null,
                    paramData = payload,
                ),
            )
            scene.updateObjectLocal(localId) { it.copy(light = params) }
        }
    }

    /**
     * Enable, update, or clear an object's light projector (`ObjectExtraParams`, Low 99,
     * `PARAMS_LIGHT_IMAGE = 0x40`) and optimistically update [SceneStore].
     */
    fun updateObjectLightImage(localId: Long, params: LightImageParams?) {
        with(session) {
            requireConnected()
            val active = params?.takeIf { it.isSpotlight }
            val payload = active?.encode() ?: ByteArray(0)
            circuit!!.send(
                Messages.objectExtraParams(
                    agentId = agentId,
                    sessionId = sessionId,
                    localId = localId,
                    paramType = PARAMS_LIGHT_IMAGE,
                    paramInUse = active != null,
                    paramData = payload,
                ),
            )
            scene.updateObjectLocal(localId) { it.copy(lightImage = active) }
        }
    }

    /**
     * Enable, update, or clear an object's sculpted prim parameters (`ObjectExtraParams`, Low 99,
     * `PARAMS_SCULPT = 0x30`) and optimistically update [SceneStore].
     *
     * Mesh records ([SculptKind.MESH]) are ignored because mesh geometry cannot be applied via
     * `PARAMS_SCULPT`.
     */
    fun updateObjectSculpt(localId: Long, sculpt: SculptInfo?) {
        with(session) {
            if (LocalMeshRegistry.isPlaceholderLocalId(localId)) return
            if (LocalMeshRegistry.containsSyntheticUuid(sculpt)) return
            if (sculpt != null && sculpt.kind == SculptKind.MESH) return
            requireConnected()
            val active = sculpt?.takeIf {
                it.kind == SculptKind.SCULPT &&
                    (it.assetId.mostSignificantBits != 0L || it.assetId.leastSignificantBits != 0L)
            }
            val payload = active?.encode() ?: ByteArray(0)
            circuit!!.send(
                Messages.objectExtraParams(
                    agentId = agentId,
                    sessionId = sessionId,
                    localId = localId,
                    paramType = SculptInfo.EXTRA_PARAM_SCULPT,
                    paramInUse = active != null,
                    paramData = payload,
                ),
            )
            scene.updateObjectLocal(localId) { it.copy(sculpt = active) }
        }
    }

    /**
     * Enable, update, or clear an object's flexible path (`ObjectExtraParams`, Low 99,
     * `PARAMS_FLEXIBLE = 0x10`) and optimistically update [SceneStore].
     */
    fun updateObjectFlexible(localId: Long, params: FlexibleParams?) {
        with(session) {
            requireConnected()
            val payload = params?.encode() ?: ByteArray(0)
            circuit!!.send(
                Messages.objectExtraParams(
                    agentId = agentId,
                    sessionId = sessionId,
                    localId = localId,
                    paramType = FlexibleParams.EXTRA_PARAM_FLEXIBLE,
                    paramInUse = params != null,
                    paramData = payload,
                ),
            )
            scene.updateObjectLocal(localId) {
                it.copy(
                    hasFlexible = params != null,
                    flexible = params,
                )
            }
        }
    }

    /**
     * Enable, update, or clear an object's PBR reflection probe (`ObjectExtraParams`, Low 99,
     * `PARAMS_REFLECTION_PROBE = 0x90`) and optimistically update [SceneStore].
     */
    fun updateObjectReflectionProbe(localId: Long, params: ReflectionProbeParams?) {
        with(session) {
            requireConnected()
            val payload = params?.encode() ?: ByteArray(0)
            circuit!!.send(
                Messages.objectExtraParams(
                    agentId = agentId,
                    sessionId = sessionId,
                    localId = localId,
                    paramType = PARAMS_REFLECTION_PROBE,
                    paramInUse = params != null,
                    paramData = payload,
                ),
            )
            scene.updateObjectLocal(localId) { it.copy(reflectionProbe = params) }
        }
    }

    /**
     * Enable or disable Animated Mesh on an object (`ObjectExtraParams`, Low 99,
     * `PARAMS_EXTENDED_MESH = 0x70`) and optimistically update [SceneStore].
     */
    fun updateObjectAnimesh(localId: Long, enabled: Boolean) {
        with(session) {
            requireConnected()
            val payload = if (enabled) ExtendedMeshFlags.encode(true) else ByteArray(0)
            circuit!!.send(
                Messages.objectExtraParams(
                    agentId = agentId,
                    sessionId = sessionId,
                    localId = localId,
                    paramType = ExtendedMeshFlags.EXTRA_PARAM_EXTENDED_MESH,
                    paramInUse = enabled,
                    paramData = payload,
                ),
            )
            scene.updateObjectLocal(localId) { it.copy(isAnimesh = enabled) }
        }
    }

    /**
     * Fetches an object's physics shape type and physical properties via the optional
     * `GetObjectPhysicsData` capability. Returns `null` gracefully when disconnected,
     * when the grid/region does not expose `GetObjectPhysicsData` (e.g. OpenSim/LocalGrid),
     * or when the request fails.
     */
    suspend fun requestObjectPhysicsData(objectId: UUID): ObjectPhysicsData? {
        with(session) {
            val capUrl = _capabilities.value["GetObjectPhysicsData"]?.takeIf { it.isNotBlank() }
                ?: return null
            val payload = Llsd.toXml(mapOf("object_ids" to listOf(objectId))).toByteArray(Charsets.UTF_8)
            val resp = try {
                http.post(
                    url = capUrl,
                    body = payload,
                    contentType = "application/llsd+xml",
                    headers = mapOf("Accept" to "application/llsd+xml"),
                    timeoutMs = 15_000,
                    maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                return null
            }
            if (resp.status !in 200..299 || resp.body.isEmpty()) return null
            val parsed = runCatching {
                ObjectPhysicsData.parseFromLlsdResponse(Llsd.parseXml(resp.body), objectId)
            }.getOrNull() ?: return null
            scene.findByFullId(objectId)?.let { existing ->
                scene.updateObjectLocal(existing.localId) { it.copy(physicsData = parsed) }
            }
            return parsed
        }
    }

    /**
     * Fetches physics shape types and properties for a batch of objects via the optional
     * `GetObjectPhysicsData` capability (verbatim URL, preserving `http://` and `https://`
     * schemes). Updates matching [SimObject]s in [scene] and returns all parsed entries.
     */
    suspend fun requestObjectPhysicsDataBatch(objectIds: List<UUID>): Map<UUID, ObjectPhysicsData> {
        if (objectIds.isEmpty()) return emptyMap()
        with(session) {
            val capUrl = _capabilities.value["GetObjectPhysicsData"]?.takeIf { it.isNotBlank() }
                ?: return emptyMap()
            val uniqueIds = objectIds.distinct()
            val payload = Llsd.toXml(mapOf("object_ids" to uniqueIds)).toByteArray(Charsets.UTF_8)
            val resp = try {
                http.post(
                    url = capUrl,
                    body = payload,
                    contentType = "application/llsd+xml",
                    headers = mapOf("Accept" to "application/llsd+xml"),
                    timeoutMs = 15_000,
                    maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                return emptyMap()
            }
            if (resp.status !in 200..299 || resp.body.isEmpty()) return emptyMap()
            val parsedMap = runCatching {
                ObjectPhysicsData.parseBatchFromLlsdResponse(Llsd.parseXml(resp.body), uniqueIds)
            }.getOrDefault(emptyMap())
            for ((objectId, parsed) in parsedMap) {
                scene.findByFullId(objectId)?.let { existing ->
                    scene.updateObjectLocal(existing.localId) { it.copy(physicsData = parsed) }
                }
            }
            return parsedMap
        }
    }

    /**
     * Fetches Land Impact and component weights (Download, Physics, Server) for a single in-world
     * object via the optional `GetObjectCost` capability and caches parsed [ObjectCostData] on the
     * matching [SimObject] in [scene]. Returns [CapabilityResourceResult.CapabilityUnavailable]
     * when `GetObjectCost` is not exposed by the current simulator.
     */
    suspend fun requestObjectCostResult(objectId: UUID): CapabilityResourceResult<ObjectCostData> {
        with(session) {
            val capUrl = _capabilities.value["GetObjectCost"]?.takeIf { it.isNotBlank() }
                ?: return CapabilityResourceResult.CapabilityUnavailable
            val payload = Llsd.toXml(mapOf("object_ids" to listOf(objectId))).toByteArray(Charsets.UTF_8)
            val resp = try {
                val _ = endpointPolicy.validateUrl(capUrl, allowUnresolvedHost = true)
                http.post(
                    url = capUrl,
                    body = payload,
                    contentType = "application/llsd+xml",
                    headers = mapOf("Accept" to "application/llsd+xml"),
                    timeoutMs = 15_000,
                    maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                return CapabilityResourceResult.Error(e.message ?: "Request failed")
            }
            if (resp.status !in 200..299) {
                return CapabilityResourceResult.Error("HTTP ${resp.status}")
            }
            if (resp.body.isEmpty()) {
                return CapabilityResourceResult.Error("Empty response")
            }
            val parsed = runCatching {
                ObjectCostData.parseFromLlsdResponse(Llsd.parseXml(resp.body), objectId)
            }.getOrNull() ?: return CapabilityResourceResult.Error("Unrecognized object cost response")
            scene.findByFullId(objectId)?.let { existing ->
                scene.updateObjectLocal(existing.localId) { it.copy(costData = parsed) }
            }
            return CapabilityResourceResult.Available(parsed)
        }
    }

    /**
     * Fetches Land Impact and component weights for multiple in-world objects via chunked,
     * concurrency-throttled `GetObjectCost` requests, parsing responses with
     * [ObjectCostData.parseAllFromLlsdResponse] and caching every entry on [SceneStore].
     *
     * Capability URLs are used verbatim with their original scheme (never blocking or rewriting
     * `http://` capability URLs used by OpenSim or custom grids).
     */
    suspend fun requestObjectCostsBatch(
        objectIds: Collection<UUID>,
        chunkSize: Int = DEFAULT_OBJECT_COST_BATCH_CHUNK_SIZE,
        maxConcurrency: Int = DEFAULT_OBJECT_COST_BATCH_CONCURRENCY,
        interChunkDelayMs: Long = DEFAULT_OBJECT_COST_BATCH_DELAY_MS,
        forceRefresh: Boolean = false,
        onProgress: (app.linkpoint.core.scene.BatchObjectCostProgress) -> Unit = {},
    ): CapabilityResourceResult<Map<UUID, ObjectCostData>> {
        with(session) {
            val capUrl = _capabilities.value["GetObjectCost"]?.takeIf { it.isNotBlank() }
                ?: return CapabilityResourceResult.CapabilityUnavailable

            val zeroUuid = UUID(0L, 0L)
            val deduplicatedIds = LinkedHashSet<UUID>()
            for (id in objectIds) {
                if (id != zeroUuid) {
                    val _ = deduplicatedIds.add(id)
                }
            }
            if (deduplicatedIds.isEmpty()) {
                onProgress(
                    app.linkpoint.core.scene.BatchObjectCostProgress(
                        completedCount = 0,
                        totalCount = 0,
                        cachedCount = 0,
                        fetchedCount = 0,
                    ),
                )
                return CapabilityResourceResult.Available(emptyMap())
            }

            val results = java.util.concurrent.ConcurrentHashMap<UUID, ObjectCostData>()
            val pendingFetch = ArrayList<UUID>(deduplicatedIds.size)
            for (id in deduplicatedIds) {
                val cached = if (!forceRefresh) scene.findByFullId(id)?.costData else null
                if (cached != null) {
                    results[id] = cached
                } else {
                    pendingFetch += id
                }
            }

            val totalCount = deduplicatedIds.size
            val cachedCount = results.size
            val completedCounter = java.util.concurrent.atomic.AtomicInteger(cachedCount)
            val fetchedCounter = java.util.concurrent.atomic.AtomicInteger(0)
            onProgress(
                app.linkpoint.core.scene.BatchObjectCostProgress(
                    completedCount = cachedCount,
                    totalCount = totalCount,
                    cachedCount = cachedCount,
                    fetchedCount = 0,
                ),
            )

            if (pendingFetch.isEmpty()) {
                return CapabilityResourceResult.Available(LinkedHashMap(results))
            }

            val safeChunkSize = chunkSize.coerceIn(1, MAX_OBJECT_COST_BATCH_CHUNK_SIZE)
            val safeConcurrency = maxConcurrency.coerceIn(1, MAX_OBJECT_COST_BATCH_CONCURRENCY)
            val safeDelayMs = interChunkDelayMs.coerceAtLeast(0L)
            val chunks = pendingFetch.chunked(safeChunkSize)
            val semaphore = kotlinx.coroutines.sync.Semaphore(safeConcurrency)
            val lastError = java.util.concurrent.atomic.AtomicReference<String?>(null)
            val anyChunkSucceeded = java.util.concurrent.atomic.AtomicBoolean(false)

            coroutineScope {
                val jobs = chunks.mapIndexed { index, chunk ->
                    async {
                        semaphore.withPermit {
                            currentCoroutineContext().ensureActive()
                            if (index > 0 && safeDelayMs > 0L) {
                                delay(safeDelayMs)
                            }
                            currentCoroutineContext().ensureActive()
                            val payload = Llsd.toXml(mapOf("object_ids" to chunk)).toByteArray(Charsets.UTF_8)
                            val resp = try {
                                // Capability URLs are opaque and used verbatim with their original scheme.
                                http.post(
                                    url = capUrl,
                                    body = payload,
                                    contentType = "application/llsd+xml",
                                    headers = mapOf("Accept" to "application/llsd+xml"),
                                    timeoutMs = 15_000,
                                    maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                lastError.set(e.message ?: "Request failed")
                                null
                            }

                            if (resp != null) {
                                if (resp.status in 200..299 && resp.body.isNotEmpty()) {
                                    val parsedMap = runCatching {
                                        ObjectCostData.parseAllFromLlsdResponse(Llsd.parseXml(resp.body))
                                    }.getOrNull()
                                    if (parsedMap != null) {
                                        anyChunkSucceeded.set(true)
                                        for ((id, cost) in parsedMap) {
                                            results[id] = cost
                                            scene.findByFullId(id)?.let { existing ->
                                                scene.updateObjectLocal(existing.localId) { it.copy(costData = cost) }
                                            }
                                        }
                                        val _ = fetchedCounter.addAndGet(parsedMap.size)
                                    } else {
                                        lastError.set("Unrecognized object cost response")
                                    }
                                } else {
                                    lastError.set(
                                        if (resp.status !in 200..299) "HTTP ${resp.status}" else "Empty response",
                                    )
                                }
                            }

                            val completed = completedCounter.addAndGet(chunk.size).coerceAtMost(totalCount)
                            onProgress(
                                app.linkpoint.core.scene.BatchObjectCostProgress(
                                    completedCount = completed,
                                    totalCount = totalCount,
                                    cachedCount = cachedCount,
                                    fetchedCount = fetchedCounter.get(),
                                ),
                            )
                        }
                    }
                }
                val _ = jobs.awaitAll()
            }

            if (!anyChunkSucceeded.get() && results.isEmpty()) {
                return CapabilityResourceResult.Error(lastError.get() ?: "Batch object cost request failed")
            }
            return CapabilityResourceResult.Available(LinkedHashMap(results))
        }
    }

    /**
     * Fetches worn attachment script memory (KB) and script URL counts via the optional
     * `AttachmentResources` capability.
     */
    suspend fun requestAttachmentResources(): CapabilityResourceResult<AttachmentResourcesReport> {
        with(session) {
            val capUrl = _capabilities.value["AttachmentResources"]?.takeIf { it.isNotBlank() }
                ?: return CapabilityResourceResult.CapabilityUnavailable
            val resp = try {
                val _ = endpointPolicy.validateUrl(capUrl, allowUnresolvedHost = true)
                http.get(
                    url = capUrl,
                    headers = mapOf("Accept" to "application/llsd+xml"),
                    timeoutMs = 15_000,
                    maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                return CapabilityResourceResult.Error(e.message ?: "Request failed")
            }
            if (resp.status !in 200..299) {
                return CapabilityResourceResult.Error("HTTP ${resp.status}")
            }
            if (resp.body.isEmpty()) {
                return CapabilityResourceResult.Error("Empty response")
            }
            val parsed = runCatching {
                AttachmentResourcesReport.parseFromLlsdResponse(Llsd.parseXml(resp.body))
            }.getOrNull() ?: return CapabilityResourceResult.Error("Unrecognized attachment resources response")
            return CapabilityResourceResult.Available(parsed)
        }
    }

    /**
     * Resolves a global parcel UUID for [parcel] using `parcel.parcelId` when available,
     * or by querying `RemoteParcelRequest` with the current region ID and agent position.
     */
    suspend fun resolveParcelIdForLandResources(parcel: ParcelInfo? = session._parcel.value): UUID? {
        with(session) {
            val direct = parcel?.parcelId?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L }
            if (direct != null) return direct
            val remoteCapUrl = _capabilities.value["RemoteParcelRequest"]?.takeIf { it.isNotBlank() }
                ?: return null
            val regionId = _region.value?.regionId?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L }
                ?: return null
            val pos = _agentPosition.value ?: Vec3.ZERO
            val payload = Llsd.toXml(
                mapOf(
                    "location" to listOf(pos.x.toDouble(), pos.y.toDouble(), pos.z.toDouble()),
                    "region_id" to regionId,
                ),
            ).toByteArray(Charsets.UTF_8)
            val resp = try {
                val _ = endpointPolicy.validateUrl(remoteCapUrl, allowUnresolvedHost = true)
                http.post(
                    url = remoteCapUrl,
                    body = payload,
                    contentType = "application/llsd+xml",
                    headers = mapOf("Accept" to "application/llsd+xml"),
                    timeoutMs = 15_000,
                    maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                return null
            }
            if (resp.status !in 200..299 || resp.body.isEmpty()) return null
            val map = runCatching { Llsd.parseXml(resp.body).asLlsdMap() }.getOrNull() ?: return null
            val resolved = when (val raw = map["parcel_id"]) {
                is UUID -> raw
                is String -> runCatching { UUID.fromString(raw.trim()) }.getOrNull()
                else -> null
            }?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L }
            if (resolved != null) {
                _parcel.value?.let { current ->
                    if (current.localId == parcel?.localId && current.parcelId == null) {
                        _parcel.value = current.copy(parcelId = resolved)
                    }
                }
            }
            return resolved
        }
    }

    /**
     * Executes the two-step `LandResources` capability flow for [parcelId]:
     * 1. POST `{"parcel_id": parcelId}` to `LandResources` to obtain `ScriptResourceSummary`
     *    and `ScriptResourceDetails` URLs.
     * 2. GET both returned URLs (validating each against [endpointPolicy] with 15-second timeouts
     *    and [Caps.MAX_CAPABILITY_RESPONSE_BYTES]) and merge into a [LandResourcesReport].
     */
    suspend fun requestLandResources(parcelId: UUID): CapabilityResourceResult<LandResourcesReport> {
        with(session) {
            val capUrl = _capabilities.value["LandResources"]?.takeIf { it.isNotBlank() }
                ?: return CapabilityResourceResult.CapabilityUnavailable
            val step1Payload = Llsd.toXml(mapOf("parcel_id" to parcelId)).toByteArray(Charsets.UTF_8)
            val step1Resp = try {
                val _ = endpointPolicy.validateUrl(capUrl, allowUnresolvedHost = true)
                http.post(
                    url = capUrl,
                    body = step1Payload,
                    contentType = "application/llsd+xml",
                    headers = mapOf("Accept" to "application/llsd+xml"),
                    timeoutMs = 15_000,
                    maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                return CapabilityResourceResult.Error(e.message ?: "Request failed")
            }
            if (step1Resp.status !in 200..299) {
                return CapabilityResourceResult.Error("HTTP ${step1Resp.status}")
            }
            if (step1Resp.body.isEmpty()) {
                return CapabilityResourceResult.Error("Empty response")
            }
            val endpoints = runCatching {
                LandResourcesEndpoints.parseFromLlsdResponse(Llsd.parseXml(step1Resp.body))
            }.getOrNull() ?: return CapabilityResourceResult.Error("Missing ScriptResourceSummary/Details URLs")

            var summaryRoot: Any? = null
            var detailsRoot: Any? = null
            var lastError: String? = null

            endpoints.summaryUrl?.let { url ->
                val r = try {
                    val _ = endpointPolicy.validateUrl(url, allowUnresolvedHost = true)
                    http.get(
                        url = url,
                        headers = mapOf("Accept" to "application/llsd+xml"),
                        timeoutMs = 15_000,
                        maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                    )
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e.message ?: "Summary fetch failed"
                    null
                }
                if (r != null) {
                    if (r.status in 200..299 && r.body.isNotEmpty()) {
                        summaryRoot = runCatching { Llsd.parseXml(r.body) }.getOrNull()
                    } else {
                        lastError = "HTTP ${r.status}"
                    }
                }
            }

            endpoints.detailsUrl?.let { url ->
                val r = try {
                    val _ = endpointPolicy.validateUrl(url, allowUnresolvedHost = true)
                    http.get(
                        url = url,
                        headers = mapOf("Accept" to "application/llsd+xml"),
                        timeoutMs = 15_000,
                        maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                    )
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e.message ?: "Details fetch failed"
                    null
                }
                if (r != null) {
                    if (r.status in 200..299 && r.body.isNotEmpty()) {
                        detailsRoot = runCatching { Llsd.parseXml(r.body) }.getOrNull()
                    } else {
                        lastError = "HTTP ${r.status}"
                    }
                }
            }

            if (summaryRoot == null && detailsRoot == null) {
                return CapabilityResourceResult.Error(lastError ?: "Failed to load parcel script resources")
            }

            return CapabilityResourceResult.Available(
                LandResourcesReport.parseSummaryAndDetails(summaryRoot, detailsRoot),
            )
        }
    }

    /**
     * Convenience helper that resolves the current parcel's UUID and fetches its [LandResourcesReport].
     */
    suspend fun requestCurrentParcelLandResources(): CapabilityResourceResult<LandResourcesReport> {
        with(session) {
            if (_capabilities.value["LandResources"].isNullOrBlank()) {
                return CapabilityResourceResult.CapabilityUnavailable
            }
            val parcelId = resolveParcelIdForLandResources(_parcel.value)
                ?: return CapabilityResourceResult.Error("Parcel ID unavailable")
            return requestLandResources(parcelId)
        }
    }

    /**
     * Updates an object's physics shape type and extra physics properties via `ObjectFlagUpdate`
     * (`Low 94`) with an `ExtraPhysics` block while preserving the object's existing
     * `Physical`, `Temporary`, `Phantom`, and `Shadows` flags.
     */
    fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData) {
        with(session) {
            requireConnected()
            val clamped = physics.clamped()
            val flags = scene.get(localId)?.updateFlags ?: 0L
            val usePhysics = (flags and 0x00000001L) != 0L
            val isTemporary = (flags and 0x00000010L) != 0L
            val isPhantom = (flags and 0x00000400L) != 0L
            val castShadows = (flags and 0x00800000L) != 0L
            circuit!!.send(
                Messages.objectFlagUpdate(
                    agentId = agentId,
                    sessionId = sessionId,
                    localId = localId,
                    usePhysics = usePhysics,
                    isTemporary = isTemporary,
                    isPhantom = isPhantom,
                    castShadows = castShadows,
                    extraPhysics = clamped,
                ),
            )
            scene.updateObjectLocal(localId) { it.copy(physicsData = clamped) }
        }
    }

    fun requestTaskInventory(localId: Long) {
        with(session) {
            requireConnected()
            scene.get(localId)?.fullId?.let { objId ->
                putTaskInventoryState(objId, TaskInventoryLoadState.Loading)
            }
            circuit!!.send(Messages.requestTaskInventory(agentId, sessionId, localId))
        }
    }

    private fun requireCanModifyTaskObject(
        localId: Long? = null,
        objectId: UUID? = null,
        message: String = "You do not have modify permission for this object.",
    ) {
        with(session) {
            val resolvedObjectId = objectId ?: localId?.let { scene.get(it)?.fullId }
            val properties = resolvedObjectId?.let { objectPropertiesBacking[it] ?: _objectProperties.value[it] }
            if (!ObjectPermissionsLogic.canControlTaskScripts(properties, selfId, _activeGroupId.value)) {
                _notices.tryEmit(ViewerNotice.Error(message, typedReason = SessionNoticeReason.NoModifyPermissionForObject))
                throw IllegalArgumentException(message)
            }
        }
    }

    fun scheduleTaskInventoryRefresh(
        localId: Long,
        expectedCircuit: Circuit,
        reqAgentId: UUID = session.agentId,
        reqSessionId: UUID = session.sessionId,
        delayMs: Long = TASK_INVENTORY_REFRESH_DELAY_MS,
    ) {
        with(session) {
            val refreshJob = scope.launch(start = CoroutineStart.LAZY) {
                delay(delayMs)
                if (_state.value == ConnectionState.CONNECTED && circuit === expectedCircuit) {
                    expectedCircuit.send(Messages.requestTaskInventory(reqAgentId, reqSessionId, localId))
                }
            }
            taskInventoryRefreshJobs.put(localId, refreshJob)?.cancel()
            val _ = refreshJob.invokeOnCompletion {
                val _ = taskInventoryRefreshJobs.remove(localId, refreshJob)
            }
            val _ = refreshJob.start()
        }
    }

    /** Rez a new default LSL script inside an in-world prim (`RezScript`, Low 304) and refresh its contents. */
    fun createTaskScript(
        localId: Long,
        name: String = "New Script",
        enabled: Boolean = true,
    ) {
        with(session) {
            requireConnected()
            requireCanModifyTaskObject(localId)
            val expectedCircuit = circuit!!
            val reqAgentId = agentId
            val reqSessionId = sessionId
            val activeGroup = _activeGroupId.value ?: UUID(0, 0)
            val scriptDefaults = defaultCreationPermissions().scripts
            expectedCircuit.send(
                Messages.rezScript(
                    agentId = reqAgentId,
                    sessionId = reqSessionId,
                    localId = localId,
                    groupId = activeGroup,
                    enabled = enabled,
                    name = name,
                    groupMask = scriptDefaults.groupMask,
                    everyoneMask = scriptDefaults.everyoneMask,
                    nextOwnerMask = scriptDefaults.nextOwnerMask,
                ),
            )
            scheduleTaskInventoryRefresh(
                localId = localId,
                expectedCircuit = expectedCircuit,
                reqAgentId = reqAgentId,
                reqSessionId = reqSessionId,
            )
            system("Created script \"$name\" in object #$localId")
        }
    }

    private fun scheduleTaskDropFolderRefresh(
        folderId: UUID,
        expectedCircuit: Circuit,
        delayMs: Long = TASK_INVENTORY_REFRESH_DELAY_MS,
    ) {
        with(session) {
            val refreshJob = scope.launch(start = CoroutineStart.LAZY) {
                delay(delayMs)
                if (_state.value == ConnectionState.CONNECTED && circuit === expectedCircuit) {
                    try {
                        fetchInventoryFolder(folderId, force = true)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        // Best-effort reconciliation; source folder remains marked stale for manual retry.
                    }
                }
            }
            taskDropFolderRefreshJobs.put(folderId, refreshJob)?.cancel()
            val _ = refreshJob.invokeOnCompletion {
                val _ = taskDropFolderRefreshJobs.remove(folderId, refreshJob)
            }
            val _ = refreshJob.start()
        }
    }

    /** Copy an inventory item into an in-world prim's contents (`UpdateTaskInventory`, Low 286) and refresh its contents. */
    fun copyInventoryToTask(localId: Long, item: InventoryItem) {
        with(session) {
            requireConnected()
            requireNotLibraryItem(item, "Library items are read-only and cannot be added to objects.", SessionNoticeReason.LibraryItemReadOnly(LibraryItemAction.ADD_TO_OBJECT))
            require(!item.isLink) { "Inventory links cannot be added to objects." }
            val invState = _inventory.value
            require(!invState.isItemInTrash(item)) { "Move this item out of Trash before adding it to an object." }
            require(InventoryItem.isTaskDroppableAssetType(item.assetType)) {
                "This item type cannot be added to objects."
            }
            requireCanModifyTaskObject(localId)
            val targetObject = scene.get(localId)
            val targetProperties = targetObject?.fullId?.let {
                objectPropertiesBacking[it] ?: _objectProperties.value[it]
            }
            val dropTarget = ObjectPermissionsLogic.classifyTaskDropTarget(
                objectProperties = targetProperties,
                objectOwnerId = targetObject?.ownerId,
                agentId = selfId,
            )
            when (
                ObjectPermissionsLogic.evaluateTaskInventoryDropEligibility(
                    target = dropTarget,
                    canOwnerTransfer = item.canOwnerTransfer,
                    rlvaAllowsRez = rlva.canRez(),
                    rlvaAllowsShare = rlva.canShare(dropTarget.recipientOwnerId),
                )
            ) {
                ObjectPermissionsLogic.TaskDropEligibility.ELIGIBLE -> Unit

                ObjectPermissionsLogic.TaskDropEligibility.RLVA_REZ_RESTRICTED -> {
                    val msg = "Rezzing objects is blocked by RLVa restrictions."
                    _notices.tryEmit(
                        ViewerNotice.Error(
                            msg,
                            typedReason = SessionNoticeReason.RlvaRezRestricted,
                        ),
                    )
                    throw IllegalArgumentException(msg)
                }

                ObjectPermissionsLogic.TaskDropEligibility.RLVA_SHARE_RESTRICTED -> {
                    val msg = "Sharing inventory is blocked by RLVa restrictions."
                    _notices.tryEmit(
                        ViewerNotice.Error(
                            msg,
                            typedReason = SessionNoticeReason.RlvaShareRestricted,
                        ),
                    )
                    throw IllegalArgumentException(msg)
                }

                ObjectPermissionsLogic.TaskDropEligibility.NO_TRANSFER_PERMISSION -> {
                    val msg = "Cannot add ${item.name} to an object you do not own because it is no-transfer."
                    _notices.tryEmit(
                        ViewerNotice.Error(
                            msg,
                            typedReason = SessionNoticeReason.NoTransferPermissionForObjectDrop(item.name),
                        ),
                    )
                    throw IllegalArgumentException(msg)
                }
            }
            val expectedCircuit = circuit!!
            val reqAgentId = agentId
            val reqSessionId = sessionId
            expectedCircuit.send(Messages.updateTaskInventory(reqAgentId, reqSessionId, localId, item))
            val shouldRefreshSourceFolder = !item.canOwnerCopy && item.parentId != Messages.NULL_UUID
            if (shouldRefreshSourceFolder) {
                markInventoryFolderStale(item.parentId)
            }
            scheduleTaskInventoryRefresh(
                localId = localId,
                expectedCircuit = expectedCircuit,
                reqAgentId = reqAgentId,
                reqSessionId = reqSessionId,
            )
            if (shouldRefreshSourceFolder) {
                scheduleTaskDropFolderRefresh(
                    folderId = item.parentId,
                    expectedCircuit = expectedCircuit,
                )
            }
            system(
                if (item.canOwnerCopy) {
                    "Added \"${item.name}\" to object #$localId"
                } else {
                    "Moved \"${item.name}\" to object #$localId"
                },
            )
        }
    }

    /**
     * Update a task inventory item's next-owner permission mask (`UpdateTaskInventory`, Low 286),
     * sanitizing via [ObjectPermissionsLogic.sanitizeNextOwnerMask] and scheduling a task inventory refresh.
     */
    fun updateTaskInventoryItemPermissions(
        localId: Long,
        objectId: UUID,
        item: TaskInventoryItem,
        desiredNextOwnerMask: Long,
    ) {
        with(session) {
            requireConnected()
            requireCanModifyTaskObject(localId, objectId)
            val properties = objectPropertiesBacking[objectId] ?: _objectProperties.value[objectId]
            if (!ObjectPermissionsLogic.canModifyTaskItem(properties, item, selfId, _activeGroupId.value)) {
                val message = "You do not have modify permission for this item."
                _notices.tryEmit(ViewerNotice.Error(message, typedReason = SessionNoticeReason.NoModifyPermissionForObject))
                throw IllegalArgumentException(message)
            }
            val sanitizedMask = ObjectPermissionsLogic.sanitizeNextOwnerMask(
                ownerMask = item.ownerMask,
                desiredNextOwnerMask = desiredNextOwnerMask,
            )
            val expectedCircuit = circuit!!
            val reqAgentId = agentId
            val reqSessionId = sessionId
            expectedCircuit.send(
                Messages.updateTaskInventory(
                    agentId = reqAgentId,
                    sessionId = reqSessionId,
                    localId = localId,
                    item = item,
                    nextOwnerMask = sanitizedMask,
                ),
            )
            scheduleTaskInventoryRefresh(
                localId = localId,
                expectedCircuit = expectedCircuit,
                reqAgentId = reqAgentId,
                reqSessionId = reqSessionId,
            )
            system("Updated next-owner permissions for \"${item.name}\" in object #$localId")
        }
    }

    fun removeTaskInventoryItem(localId: Long, objectId: UUID, itemId: UUID) {
        with(session) {
            requireConnected()
            requireCanModifyTaskObject(localId, objectId)
            circuit!!.send(Messages.removeTaskInventory(agentId, sessionId, localId, itemId))
            val updatedItems = taskInventoriesBacking.computeIfPresent(objectId) { _, existing ->
                existing.filterNot { it.itemId == itemId }
            }
            if (updatedItems != null) {
                _taskInventories.value = taskInventoriesBacking.toMap()
                putTaskInventoryState(objectId, TaskInventoryLoadState.Loaded(updatedItems))
            }
            synchronized(scriptRunningStatesLock) {
                if (scriptRunningStatesBacking.remove(objectId to itemId) != null) {
                    _scriptRunningStates.value = scriptRunningStatesBacking.toMap()
                }
            }
        }
    }

    fun queryScriptRunning(objectId: UUID, itemId: UUID) {
        with(session) {
            requireConnected()
            circuit!!.send(Messages.getScriptRunning(agentId, sessionId, objectId, itemId))
        }
    }

    fun setScriptRunning(objectId: UUID, itemId: UUID, running: Boolean) {
        with(session) {
            requireConnected()
            requireCanModifyTaskObject(objectId = objectId)
            val expectedCircuit = circuit!!
            val reqAgentId = agentId
            val reqSessionId = sessionId
            expectedCircuit.send(Messages.setScriptRunning(reqAgentId, reqSessionId, objectId, itemId, running))
            synchronized(scriptRunningStatesLock) {
                val key = objectId to itemId
                val cur = scriptRunningStatesBacking[key]
                val next = cur?.copy(running = running) ?: ScriptRunStatus(objectId, itemId, running = running, mono = true)
                scriptRunningStatesBacking[key] = next
                _scriptRunningStates.value = scriptRunningStatesBacking.toMap()
            }
            scope.launch {
                delay(150L)
                if (_state.value == ConnectionState.CONNECTED && circuit === expectedCircuit) {
                    expectedCircuit.send(Messages.getScriptRunning(reqAgentId, reqSessionId, objectId, itemId))
                }
            }
        }
    }

    fun resetScript(objectId: UUID, itemId: UUID) {
        with(session) {
            requireConnected()
            requireCanModifyTaskObject(objectId = objectId)
            circuit!!.send(Messages.scriptReset(agentId, sessionId, objectId, itemId))
            system("Reset script")
        }
    }

    /**
     * Fetch the UTF-8 text of a Notecard (`assetType == 7`) or LSL Script (`assetType == 10`)
     * via the region's `ViewerAsset` capability (with disk cache support).
     */
    suspend fun fetchAssetText(assetId: UUID, assetType: Int): String {
        with(session) {
            if (isSentinelTextAssetId(assetId)) {
                throw java.io.IOException("This asset has no readable asset ID.")
            }
            if (assetType == 7) return readNotecard(assetId).first
            if (assetType == FT_LANDMARK) {
                return String(fetchLandmarkAssetBytes(assetId, timeoutMs = 20_000), Charsets.UTF_8)
            }
            val paramName = when (assetType) {
                10 -> "lsltext_id"
                else -> "asset_id"
            }
            val cacheKey = if (assetType == 10) scriptAssetCacheKey(assetId) else "${paramName}_$assetId"
            val cached = withContext(Dispatchers.IO) { assetDiskCache?.get(cacheKey) }
            val bytes = if (cached != null) {
                cached
            } else {
                requireConnected()
                val cap = _capabilities.value["ViewerAsset"]?.takeIf { it.isNotBlank() }
                    ?: throw java.io.IOException("This region does not advertise ViewerAsset")
                val expectedDirGen = assetDiskCache?.dirGeneration()
                val url = ViewerSession.viewerAssetUrl(cap, paramName, assetId)
                val r = http.get(url, mapOf("Accept" to "application/octet-stream"), 20_000)
                if (!r.ok) throw java.io.IOException("Asset download failed (HTTP ${r.status})")
                withContext(Dispatchers.IO) {
                    assetDiskCache?.put(cacheKey, r.body, expectedDirGeneration = expectedDirGen)
                }
                r.body
            }
            return String(bytes, Charsets.UTF_8)
        }
    }

    /**
     * Fetch raw JPEG 2000 texture bytes for `.oxp` backup export, checking the disk cache first,
     * then HTTP `GetTexture` / `ViewerAsset`, and finally UDP `RequestImage` fallback.
     */
    suspend fun fetchRawTextureBytesForExport(textureId: UUID): ByteArray? {
        with(session) {
            // The null UUID and Bakes on Mesh sentinels name no texture asset:
            // never serve a poisoned disk entry or download ?texture_id= for
            // one. The blank and built-in invisible textures stay fetchable --
            // they are real texture assets a face can legitimately carry.
            if (textureId.mostSignificantBits == 0L && textureId.leastSignificantBits == 0L) return null
            if (AvatarTextureSlots.isBomSentinel(textureId)) return null
            val cacheKey = textureAssetCacheKey(textureId)
            val rawTextureCache = textureDiskCache ?: assetDiskCache
            val cached = withContext(Dispatchers.IO) { rawTextureCache?.get(cacheKey) }
            if (cached != null && cached.isNotEmpty()) return cached
            if (_state.value != ConnectionState.CONNECTED) return null
            val expectedDirGen = rawTextureCache?.dirGeneration()
            val textureCap = (_capabilities.value["GetTexture"] ?: _capabilities.value["ViewerAsset"])?.takeIf { it.isNotBlank() }
            val bytes = if (textureCap != null) {
                val url = ViewerSession.viewerAssetUrl(textureCap, "texture_id", textureId)
                val resp = try {
                    http.get(url, mapOf("Accept" to "image/x-j2c, application/octet-stream"), 15_000)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (resp != null && resp.ok && resp.body.isNotEmpty()) {
                    resp.body
                } else {
                    fetchRawTextureBytesViaUdp(textureId)?.takeIf { it.isNotEmpty() }
                }
            } else {
                fetchRawTextureBytesViaUdp(textureId)?.takeIf { it.isNotEmpty() }
            }
            if (bytes != null) {
                withContext(Dispatchers.IO) {
                    rawTextureCache?.put(cacheKey, bytes, expectedDirGeneration = expectedDirGen)
                }
            }
            return bytes
        }
    }

    /**
     * Fetch raw asset bytes (PBR material, sound, animation, notecard, or script) for `.oxp`
     * backup export via `ViewerAsset` HTTP capability with UDP `TransferRequest` fallback.
     */
    suspend fun fetchRawAssetBytesForExport(assetId: UUID, assetType: Int): ByteArray? {
        with(session) {
            if (assetType == 0 || assetType == 12 || assetType == 15 || assetType == 18 || assetType == 19) {
                return fetchRawTextureBytesForExport(assetId)
            }
            // Non-texture export (sound/notecard/script/animation/material):
            // the null UUID and the blank/invisible/default-avatar/BoM
            // texture sentinels can
            // never name such an asset, so refuse the full sentinel set before
            // any disk-cache serve or ViewerAsset/UDP fetch, matching the
            // notecard/landmark/LSL paths.
            if (isSentinelTextAssetId(assetId)) return null
            val paramName = when (assetType) {
                1, 17 -> "sound_id"
                7 -> "notecard_id"
                10 -> "lsltext_id"
                20 -> "animatn_id"
                57 -> "material_id"
                else -> "asset_id"
            }
            val cacheKey = if (assetType == 10) scriptAssetCacheKey(assetId) else "${paramName}_$assetId"
            val cached = withContext(Dispatchers.IO) { assetDiskCache?.get(cacheKey) }
            if (cached != null && cached.isNotEmpty()) return cached
            if (_state.value != ConnectionState.CONNECTED) return null
            val expectedDirGen = assetDiskCache?.dirGeneration()
            val cap = _capabilities.value["ViewerAsset"]?.takeIf { it.isNotBlank() }
            val bytes = if (cap != null) {
                val url = ViewerSession.viewerAssetUrl(cap, paramName, assetId)
                val resp = try {
                    http.get(url, mapOf("Accept" to "application/octet-stream"), 20_000)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (resp != null && resp.ok && resp.body.isNotEmpty()) {
                    resp.body
                } else {
                    fetchAssetBytesViaUdp(assetId, assetType)?.takeIf { it.isNotEmpty() }
                }
            } else {
                fetchAssetBytesViaUdp(assetId, assetType)?.takeIf { it.isNotEmpty() }
            }
            if (bytes != null) {
                withContext(Dispatchers.IO) {
                    assetDiskCache?.put(cacheKey, bytes, expectedDirGeneration = expectedDirGen)
                }
            }
            return bytes
        }
    }

    /**
     * Fetch the raw bytes of a task-inventory asset (such as a modifiable LSL script or prim
     * notecard whose asset UUID is masked to `UUID(0, 0)` by the simulator) via UDP
     * `TransferRequest` (`LLTST_SIM_INV_ITEM = 3`).
     *
     * Throws [java.io.IOException] if the simulator denies access, reports an error, or times out.
     */
    suspend fun fetchTaskAssetBytes(
        taskId: UUID,
        itemId: UUID,
        assetType: Int = 10,
        ownerId: UUID? = null,
        assetId: UUID? = null,
    ): ByteArray {
        with(session) {
            // The null UUID and the blank/invisible/BoM texture sentinels can
            // never name a task prim or a task-inventory item: refuse before
            // sending a TransferRequest the simulator can only reject (or, for
            // a poisoned record, misroute). A sentinel owner falls back to the
            // agent like a null/masked owner, and a sentinel asset id is
            // treated as masked -- the transfer is identified by task + item,
            // exactly as when the simulator masks the asset UUID to UUID(0, 0).
            if (isSentinelTextAssetId(taskId)) {
                throw java.io.IOException("This task item has no readable task ID.")
            }
            if (isSentinelTextAssetId(itemId)) {
                throw java.io.IOException("This task item has no readable item ID.")
            }
            requireConnected()
            val c = circuit ?: throw java.io.IOException("Not connected to simulator")
            val transferId = UUID.randomUUID()
            val pending = PendingUdpTransfer(transferId)
            activeUdpTransfers[transferId] = pending
            var completed = false
            try {
                val effectiveOwner =
                    ownerId?.takeUnless { isSentinelTextAssetId(it) } ?: agentId
                val effectiveAsset =
                    assetId?.takeUnless { isSentinelTextAssetId(it) } ?: UUID(0L, 0L)
                c.send(
                    Messages.transferSimInvItemRequest(
                        transferId = transferId,
                        agentId = agentId,
                        sessionId = sessionId,
                        ownerId = effectiveOwner,
                        taskId = taskId,
                        itemId = itemId,
                        assetId = effectiveAsset,
                        assetType = assetType,
                    ),
                )
                val bytes = withTimeoutOrNull(udpTransferTimeoutMs) { pending.completion.await() }
                completed = pending.completion.isCompleted
                if (bytes != null) {
                    return bytes
                }
                val (noun, capitalizedNoun) = when (assetType) {
                    10 -> "script" to "Script"
                    7 -> "notecard" to "Notecard"
                    else -> "asset" to "Asset"
                }
                val status = pending.failureStatus
                val message = when (status) {
                    Messages.TRANSFER_STATUS_INSUFFICIENT_PERMISSIONS ->
                        "Simulator denied access to this $noun (insufficient permissions)"

                    Messages.TRANSFER_STATUS_UNKNOWN_SOURCE ->
                        "$capitalizedNoun source was not found on the simulator"

                    Messages.TRANSFER_STATUS_ABORT ->
                        "Simulator aborted the $noun transfer"

                    Messages.TRANSFER_STATUS_ERROR ->
                        "Simulator reported an error while transferring the $noun"

                    null ->
                        "Timed out waiting for $noun transfer from simulator"

                    else ->
                        "$capitalizedNoun transfer failed (status $status)"
                }
                if (status == Messages.TRANSFER_STATUS_INSUFFICIENT_PERMISSIONS) {
                    throw InsufficientTransferPermissionsException(message)
                }
                throw java.io.IOException(message)
            } finally {
                val _ = activeUdpTransfers.remove(transferId, pending)
                if (!completed) {
                    circuit?.send(Messages.transferAbort(transferId))
                }
            }
        }
    }

    /**
     * Fetch the UTF-8 text of a task-inventory asset (such as a modifiable LSL script whose asset
     * UUID is masked to `UUID(0, 0)` by the simulator) via UDP `TransferRequest`
     * (`LLTST_SIM_INV_ITEM = 3`).
     *
     * Throws [java.io.IOException] if the simulator denies access, reports an error, or times out.
     */
    suspend fun fetchTaskAssetText(
        taskId: UUID,
        itemId: UUID,
        assetType: Int = 10,
        ownerId: UUID? = null,
        assetId: UUID? = null,
    ): String = with(session) {
        String(
            fetchTaskAssetBytes(
                taskId = taskId,
                itemId = itemId,
                assetType = assetType,
                ownerId = ownerId,
                assetId = assetId,
            ),
            Charsets.UTF_8,
        )
    }

    /**
     * Fetch and parse a task-inventory notecard (`AT_NOTECARD = 7`), preserving any
     * `LLEmbeddedItems` block via [NotecardParser.parse].
     *
     * When [assetId] is present and non-null, fetches via the region's `ViewerAsset` capability
     * ([fetchNotecardByAssetId]). When [assetId] is null or masked (`NULL_UUID`), falls back to
     * UDP `TransferRequest` (`LLTST_SIM_INV_ITEM = 3`) via [fetchTaskAssetBytes].
     */
    suspend fun fetchTaskNotecard(
        taskId: UUID,
        itemId: UUID,
        ownerId: UUID? = null,
        assetId: UUID? = null,
    ): ParsedNotecard {
        with(session) {
            // A sentinel asset id is masked, not readable: fall back to the
            // task transfer instead of failing the ViewerAsset fetch.
            val readableAssetId = assetId?.takeUnless { isSentinelTextAssetId(it) }
            if (readableAssetId != null) {
                return fetchNotecardByAssetId(readableAssetId)
            }
            val bytes = fetchTaskAssetBytes(
                taskId = taskId,
                itemId = itemId,
                assetType = 7,
                ownerId = ownerId,
                assetId = null,
            )
            return NotecardParser.parse(bytes)
        }
    }

    /**
     * Fetch raw Landmark asset bytes using the canonical disk cache key (`landmark_id_<uuid>`)
     * with read-only fallback to legacy `landmark_<uuid>` entries, bounded HTTP concurrency,
     * and in-flight request deduplication across Favorites and World Map resolution.
     */
    suspend fun fetchLandmarkAssetBytes(assetId: UUID, timeoutMs: Int): ByteArray {
        with(session) {
            if (isSentinelTextAssetId(assetId)) {
                throw java.io.IOException("This landmark has no readable asset ID.")
            }
            val canonicalKey = "landmark_id_$assetId"
            val legacyKey = "landmark_$assetId"
            val cached = withContext(Dispatchers.IO) {
                assetDiskCache?.get(canonicalKey) ?: assetDiskCache?.get(legacyKey)
            }
            if (cached != null) return cached

            requireConnected()
            val cap = _capabilities.value["ViewerAsset"]?.takeIf { it.isNotBlank() }
                ?: throw java.io.IOException("This region does not advertise ViewerAsset")
            val url = ViewerSession.viewerAssetUrl(cap, "landmark_id", assetId)

            val newDeferred = CompletableDeferred<ByteArray>()
            val existing = inFlightLandmarkFetches.putIfAbsent(assetId, newDeferred)
            if (existing != null) {
                return existing.await()
            }

            val expectedDirGen = assetDiskCache?.dirGeneration()
            val fetchJob = scope.launch(Dispatchers.IO) {
                try {
                    val bytes = landmarkHttpSemaphore.withPermit {
                        val r = http.get(url, mapOf("Accept" to "application/octet-stream"), timeoutMs)
                        if (!r.ok) throw java.io.IOException("Asset download failed (HTTP ${r.status})")
                        assetDiskCache?.put(canonicalKey, r.body, expectedDirGeneration = expectedDirGen)
                        r.body
                    }
                    val _ = newDeferred.complete(bytes)
                } catch (e: CancellationException) {
                    newDeferred.cancel(e)
                    throw e
                } catch (t: Throwable) {
                    val _ = newDeferred.completeExceptionally(t)
                } finally {
                    val _ = inFlightLandmarkFetches.remove(assetId, newDeferred)
                }
            }
            val _ = newDeferred.invokeOnCompletion { cause ->
                if (cause is CancellationException) {
                    fetchJob.cancel(cause)
                }
            }
            return newDeferred.await()
        }
    }

    fun cancelMapLandmarkResolutionJobs() {
        with(session) {
            val jobs = ArrayList(mapLandmarkResolutionJobs)
            mapLandmarkResolutionJobs.clear()
            jobs.forEach { it.cancel() }
        }
    }

    fun cancelInFlightLandmarkFetches() {
        with(session) {
            val pending = ArrayList(inFlightLandmarkFetches.values)
            inFlightLandmarkFetches.clear()
            pending.forEach { it.cancel() }
        }
    }

    /**
     * Run the Firestorm-compatible LSL preprocessor off the main thread (`Dispatchers.Default`),
     * resolving `#include` targets from agent inventory (and optional local storage) on `Dispatchers.IO`.
     */
    suspend fun preprocessLslScript(
        source: String,
        scriptName: String,
        assetId: UUID? = null,
        config: LslPreprocessorConfig = session.lslPreprocessorConfigProvider(),
    ): LslPreprocessorResult = with(session) {
        withContext(Dispatchers.Default) {
            val localReader = lslLocalIncludeReader
            val resolver = InventoryLslIncludeResolver(
                inventoryProvider = { _inventory.value },
                fetchAssetText = { includeAssetId ->
                    withContext(Dispatchers.IO) {
                        fetchAssetText(includeAssetId, assetType = 10)
                    }
                },
                localIncludeReader = if (config.localIncludeFolderUri.isNullOrBlank() || localReader == null) {
                    null
                } else {
                    { includeName ->
                        withContext(Dispatchers.IO) {
                            localReader(includeName)
                        }
                    }
                },
            )
            LslPreprocessor.preprocess(
                source = source,
                config = config,
                context = LslPreprocessorContext(
                    scriptName = scriptName,
                    assetId = assetId,
                    agentId = selfId,
                    agentName = selfName,
                ),
                includeResolver = resolver,
            )
        }
    }

    /**
     * Save and compile a script (LSL Mono, LSL2, or SLua) inside an in-world object via the
     * two-step `UpdateScriptTask` capability.
     */
    suspend fun saveTaskScript(
        taskId: UUID,
        itemId: UUID,
        source: String,
        target: ScriptTarget = ScriptTarget.MONO,
        running: Boolean = true,
        scriptName: String? = null,
        preprocess: Boolean = true,
        preprocessorConfig: LslPreprocessorConfig? = null,
    ): ScriptCompileResult {
        with(session) {
            requireConnected()
            requireCanModifyTaskObject(objectId = taskId)
            val expectedCircuit = circuit
            val reqAgentId = agentId
            val reqSessionId = sessionId
            val loadedItem = (taskInventoriesBacking[taskId] ?: _taskInventories.value[taskId])
                ?.firstOrNull { it.itemId == itemId }
            if (loadedItem != null) {
                val properties = objectPropertiesBacking[taskId] ?: _objectProperties.value[taskId]
                if (!ObjectPermissionsLogic.canModifyTaskItem(properties, loadedItem, selfId, _activeGroupId.value)) {
                    val message = "You do not have modify permission for this script."
                    _notices.tryEmit(ViewerNotice.Error(message, typedReason = SessionNoticeReason.NoModifyPermissionForScript))
                    throw IllegalArgumentException(message)
                }
            }
            val effectiveConfig = (preprocessorConfig ?: lslPreprocessorConfigProvider()).sanitized()
            val uploadSource = if (target.language == ScriptLanguage.LSL && preprocess && effectiveConfig.enabled) {
                val preproc = preprocessLslScript(
                    source = source,
                    scriptName = scriptName ?: loadedItem?.name ?: "script.lsl",
                    assetId = loadedItem?.assetId,
                    config = effectiveConfig,
                )
                if (preproc.hasErrors) {
                    return ScriptCompileResult(
                        success = false,
                        compiled = false,
                        running = false,
                        errors = preproc.errors.map { it.formatForCompilerBanner() },
                        newAssetId = null,
                        preprocessorDiagnostics = preproc.errors,
                    )
                }
                preproc.encodedOutput
            } else {
                source
            }
            val cap = _capabilities.value["UpdateScriptTask"]
                ?: throw java.io.IOException("This region does not advertise UpdateScriptTask")
            val expectedDirGen = assetDiskCache?.dirGeneration()
            val targetWire = target.wireValueFor(_gridCapabilityProfile.value.sluaTargetWireValue)
            val reqBody = Llsd.toXml(
                mapOf(
                    "task_id" to taskId,
                    "item_id" to itemId,
                    "is_script_running" to if (running) 1 else 0,
                    "target" to targetWire,
                ),
            )
            val step1 = http.post(cap, reqBody.toByteArray(), "application/llsd+xml", mapOf("Accept" to "application/llsd+xml"), 30_000)
            if (!step1.ok) throw java.io.IOException("UpdateScriptTask request failed (HTTP ${step1.status})")
            val m1 = Llsd.parseXml(step1.body).asLlsdMap()
                ?: throw java.io.IOException("Malformed UpdateScriptTask response")
            val uploader = m1["uploader"]?.toString()
            if (uploader.isNullOrBlank()) {
                val err = m1["error"].asLlsdMap()?.get("message")?.toString() ?: m1["state"]?.toString() ?: "Script upload denied"
                throw java.io.IOException(err)
            }
            validateUploaderUrl(uploader)
            val uploadBytes = uploadSource.toByteArray(Charsets.UTF_8)
            val step2 = http.post(
                uploader,
                uploadBytes,
                "application/octet-stream",
                mapOf("Accept" to "application/llsd+xml"),
                60_000,
            )
            if (!step2.ok) throw java.io.IOException("Script upload failed (HTTP ${step2.status})")
            val m2 = Llsd.parseXml(step2.body).asLlsdMap().orEmpty()
            val compiled = when (val c = m2["compiled"]) {
                is Boolean -> c
                is Number -> c.toInt() != 0
                else -> m2["state"]?.toString() == "complete"
            }
            val errors = m2["errors"].asLlsdList().orEmpty().mapNotNull { it?.toString()?.takeIf(String::isNotBlank) }
            val newAssetId = parseReadableTextAssetId(m2["new_asset"])
            val success = m2["state"]?.toString() == "complete" || compiled
            val finalControlledRunning = compiled && running
            synchronized(scriptRunningStatesLock) {
                scriptRunningStatesBacking[taskId to itemId] = ScriptRunStatus(
                    objectId = taskId,
                    itemId = itemId,
                    running = finalControlledRunning,
                    mono = target.isMono,
                    target = target,
                )
                _scriptRunningStates.value = scriptRunningStatesBacking.toMap()
            }
            if (newAssetId != null) {
                withContext(Dispatchers.IO) {
                    assetDiskCache?.put(
                        scriptAssetCacheKey(newAssetId),
                        uploadBytes,
                        expectedDirGeneration = expectedDirGen,
                    )
                }
                val updated = taskInventoriesBacking.computeIfPresent(taskId) { _, list ->
                    list.map { if (it.itemId == itemId) it.copy(assetId = newAssetId) else it }
                }
                if (updated != null) {
                    _taskInventories.value = taskInventoriesBacking.toMap()
                    putTaskInventoryState(taskId, TaskInventoryLoadState.Loaded(updated))
                }
            } else if (success && expectedCircuit != null) {
                val localId = scene.findByFullId(taskId)?.localId
                if (localId != null) {
                    scheduleTaskInventoryRefresh(
                        localId = localId,
                        expectedCircuit = expectedCircuit,
                        reqAgentId = reqAgentId,
                        reqSessionId = reqSessionId,
                    )
                }
            }
            return ScriptCompileResult(
                success = success,
                compiled = compiled && errors.isEmpty(),
                running = finalControlledRunning,
                errors = errors,
                newAssetId = newAssetId,
            )
        }
    }

    /**
     * Sequentially fetch and recompile all [scripts] inside task object [taskId] to [target].
     *
     * Delegates to [BulkScriptRecompiler.recompileTaskScripts].
     */
    suspend fun recompileTaskScripts(
        taskId: UUID,
        scripts: List<TaskInventoryItem>,
        target: ScriptTarget,
        onProgress: (BulkScriptRecompileProgress) -> Unit = {},
    ): BulkScriptRecompileProgress {
        with(session) {
            requireConnected()
            return BulkScriptRecompiler.recompileTaskScripts(
                session = this,
                taskId = taskId,
                scripts = scripts,
                target = target,
                propertiesLookup = { objectPropertiesBacking[taskId] ?: _objectProperties.value[taskId] },
                onProgress = onProgress,
            )
        }
    }

    /** Backward-compatible overload accepting [isMono] for legacy LSL Mono / LSL2 callers. */
    suspend fun saveTaskScript(
        taskId: UUID,
        itemId: UUID,
        source: String,
        isMono: Boolean,
        running: Boolean = true,
    ): ScriptCompileResult = with(session) {
        saveTaskScript(
            taskId = taskId,
            itemId = itemId,
            source = source,
            target = ScriptTarget.fromMonoFlag(isMono),
            running = running,
        )
    }

    /**
     * Save and compile a script (LSL Mono, LSL2, or SLua) stored in the resident's Inventory via
     * the two-step `UpdateScriptAgent` capability.
     */
    suspend fun saveAgentScript(
        itemId: UUID,
        source: String,
        target: ScriptTarget = ScriptTarget.MONO,
        scriptName: String? = null,
        preprocess: Boolean = true,
        preprocessorConfig: LslPreprocessorConfig? = null,
    ): ScriptCompileResult {
        with(session) {
            requireConnected()
            val existingItem = _inventory.value.findItem(itemId)
            val resolvedItemId = existingItem?.let { existing ->
                requireEditableInventoryItem(existing, "script").id
            } ?: itemId
            val effectiveConfig = (preprocessorConfig ?: lslPreprocessorConfigProvider()).sanitized()
            val uploadSource = if (target.language == ScriptLanguage.LSL && preprocess && effectiveConfig.enabled) {
                val preproc = preprocessLslScript(
                    source = source,
                    scriptName = scriptName ?: existingItem?.name ?: "script.lsl",
                    assetId = existingItem?.assetId,
                    config = effectiveConfig,
                )
                if (preproc.hasErrors) {
                    return ScriptCompileResult(
                        success = false,
                        compiled = false,
                        running = false,
                        errors = preproc.errors.map { it.formatForCompilerBanner() },
                        newAssetId = null,
                        preprocessorDiagnostics = preproc.errors,
                    )
                }
                preproc.encodedOutput
            } else {
                source
            }
            val cap = _capabilities.value["UpdateScriptAgent"]
                ?: throw java.io.IOException("This region does not advertise UpdateScriptAgent")
            val expectedDirGen = assetDiskCache?.dirGeneration()
            val targetWire = target.wireValueFor(_gridCapabilityProfile.value.sluaTargetWireValue)
            val reqBody = Llsd.toXml(
                mapOf(
                    "item_id" to resolvedItemId,
                    "target" to targetWire,
                ),
            )
            val step1 = http.post(cap, reqBody.toByteArray(), "application/llsd+xml", mapOf("Accept" to "application/llsd+xml"), 30_000)
            if (!step1.ok) throw java.io.IOException("UpdateScriptAgent request failed (HTTP ${step1.status})")
            val m1 = Llsd.parseXml(step1.body).asLlsdMap()
                ?: throw java.io.IOException("Malformed UpdateScriptAgent response")
            val uploader = m1["uploader"]?.toString()
            if (uploader.isNullOrBlank()) {
                val err = m1["error"].asLlsdMap()?.get("message")?.toString() ?: m1["state"]?.toString() ?: "Script upload denied"
                throw java.io.IOException(err)
            }
            validateUploaderUrl(uploader)
            val uploadBytes = uploadSource.toByteArray(Charsets.UTF_8)
            val step2 = http.post(
                uploader,
                uploadBytes,
                "application/octet-stream",
                mapOf("Accept" to "application/llsd+xml"),
                60_000,
            )
            if (!step2.ok) throw java.io.IOException("Script upload failed (HTTP ${step2.status})")
            val m2 = Llsd.parseXml(step2.body).asLlsdMap().orEmpty()
            val compiled = when (val c = m2["compiled"]) {
                is Boolean -> c
                is Number -> c.toInt() != 0
                else -> m2["state"]?.toString() == "complete"
            }
            val errors = m2["errors"].asLlsdList().orEmpty().mapNotNull { it?.toString()?.takeIf(String::isNotBlank) }
            val newAssetId = parseReadableTextAssetId(m2["new_asset"])
            if (newAssetId != null) {
                withContext(Dispatchers.IO) {
                    assetDiskCache?.put(
                        scriptAssetCacheKey(newAssetId),
                        uploadBytes,
                        expectedDirGeneration = expectedDirGen,
                    )
                }
                updateInventoryState { state, _ ->
                    val updatedItems = state.items.mapValues { (_, list) ->
                        list.map { item -> if (item.id == resolvedItemId) item.copy(assetId = newAssetId).withRecomputedCrc32() else item }
                    }
                    state.copy(items = updatedItems)
                }
            }
            return ScriptCompileResult(
                success = m2["state"]?.toString() == "complete" || compiled,
                compiled = compiled && errors.isEmpty(),
                running = false,
                errors = errors,
                newAssetId = newAssetId,
            )
        }
    }

    /** Backward-compatible overload accepting [isMono] for legacy LSL Mono / LSL2 callers. */
    suspend fun saveAgentScript(
        itemId: UUID,
        source: String,
        isMono: Boolean,
    ): ScriptCompileResult = with(session) {
        saveAgentScript(
            itemId = itemId,
            source = source,
            target = ScriptTarget.fromMonoFlag(isMono),
        )
    }

    companion object {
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
}
