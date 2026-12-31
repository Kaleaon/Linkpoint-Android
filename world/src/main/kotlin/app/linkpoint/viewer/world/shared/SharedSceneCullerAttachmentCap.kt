package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import java.util.UUID

internal fun SharedSceneCuller.isRiggedBodyAttachment(
    obj: SimObject,
    isRiggedMesh: (UUID) -> Boolean,
): Boolean {
    val sculpt = obj.sculpt ?: return false
    return sculpt.kind == SculptKind.MESH && isRiggedMesh(sculpt.assetId)
}

internal fun SharedSceneCuller.attachmentRanksAhead(
    riggedA: Boolean,
    radiusA: Float,
    localIdA: Long,
    riggedB: Boolean,
    radiusB: Float,
    localIdB: Long,
): Boolean {
    if (riggedA != riggedB) return riggedA
    if (radiusA != radiusB) return radiusA > radiusB
    return localIdA < localIdB
}

internal fun SharedSceneCuller.capSingleAvatarAttachmentsInPlace(
    candidates: ArrayList<SceneDrawCandidate>,
    startIndex: Int,
    maxAttachmentsPerAvatar: Int,
    isRiggedMesh: (UUID) -> Boolean,
    scratch: SharedSceneCuller.Scratch,
): Int {
    val count = candidates.size - startIndex
    if (count <= maxAttachmentsPerAvatar) return 0
    scratch.ensureAttachmentRankBuffers(attachmentCount = count)
    val primGroupIds = scratch.attGroupIds
    val groupRootIds = scratch.attGroupRootIds
    val groupRiggedFlags = scratch.attGroupRiggedFlags
    val groupRadii = scratch.attGroupRadii
    val groupOrder = scratch.attGroupOrder
    val groupKeepFlags = scratch.attGroupKeepFlags

    // Group candidate prims by attachment linkset root (attachRoot.localId) with zero allocations.
    // SceneStore.bodyAttachmentsOf emits linkset subtrees contiguously, so checking the last group
    // first is an O(1) hit in the common case.
    var groupCount = 0
    for (k in 0 until count) {
        val c = candidates[startIndex + k]
        val rootId = c.attachRoot?.localId ?: c.obj.localId
        val rigged = isRiggedBodyAttachment(c.obj, isRiggedMesh)
        val radius = c.attachRoot?.let { attachmentSizeCullRadius(c.obj, it) } ?: worldObjectRadius(c.obj)
        var groupIdx = -1
        if (groupCount > 0 && groupRootIds[groupCount - 1] == rootId) {
            groupIdx = groupCount - 1
        } else {
            for (g in 0 until groupCount) {
                if (groupRootIds[g] == rootId) {
                    groupIdx = g
                    break
                }
            }
        }
        if (groupIdx < 0) {
            groupIdx = groupCount
            groupRootIds[groupIdx] = rootId
            groupRiggedFlags[groupIdx] = rigged
            groupRadii[groupIdx] = radius
            groupOrder[groupIdx] = groupIdx
            groupCount++
        } else {
            if (rigged) groupRiggedFlags[groupIdx] = true
            if (radius > groupRadii[groupIdx]) groupRadii[groupIdx] = radius
        }
        primGroupIds[k] = groupIdx
    }
    if (groupCount <= maxAttachmentsPerAvatar) return 0

    // In-place insertion sort on linkset groups (typical avatar has <= 38 worn linksets),
    // zero heap allocations, deterministic order: rigged first, then largest max prim radius,
    // then ascending attachRoot.localId.
    for (i in 1 until groupCount) {
        val g = groupOrder[i]
        val rig = groupRiggedFlags[g]
        val rad = groupRadii[g]
        val rootId = groupRootIds[g]
        var j = i - 1
        while (j >= 0) {
            val prevG = groupOrder[j]
            if (!attachmentRanksAhead(rig, rad, rootId, groupRiggedFlags[prevG], groupRadii[prevG], groupRootIds[prevG])) {
                break
            }
            groupOrder[j + 1] = prevG
            j--
        }
        groupOrder[j + 1] = g
    }

    for (r in 0 until groupCount) {
        groupKeepFlags[groupOrder[r]] = r < maxAttachmentsPerAvatar
    }

    var outIdx = startIndex
    for (k in 0 until count) {
        if (groupKeepFlags[primGroupIds[k]]) {
            val srcIdx = startIndex + k
            if (outIdx != srcIdx) {
                candidates[outIdx] = candidates[srcIdx]
            }
            outIdx++
        }
    }
    val dropped = candidates.size - outIdx
    while (candidates.size > outIdx) {
        val _ = candidates.removeAt(candidates.lastIndex)
    }
    return dropped
}

internal fun SharedSceneCuller.enforcePerAvatarAttachmentCapUnindexed(
    candidates: ArrayList<SceneDrawCandidate>,
    selfLocalId: Long?,
    isolatedLocalId: Long?,
    friendAvatarIds: Set<UUID>,
    alwaysShowFriends: Boolean,
    maxAttachmentsPerAvatar: Int,
    isRiggedMesh: (UUID) -> Boolean,
    scratch: SharedSceneCuller.Scratch,
    avatarOverrides: Map<UUID, AvatarRenderOverride> = emptyMap(),
): Int {
    val totalCandidates = candidates.size
    if (totalCandidates <= maxAttachmentsPerAvatar) return 0
    var attCount = 0
    for (i in 0 until totalCandidates) {
        val c = candidates[i]
        val owner = c.ownerAvatar ?: continue
        if (owner.localId == selfLocalId) continue
        if (c.obj.localId == isolatedLocalId) continue
        val ownerFullId = owner.fullId
        if (ownerFullId != null && avatarOverrides[ownerFullId] == AvatarRenderOverride.ALWAYS_RENDER) continue
        if (alwaysShowFriends && ownerFullId != null && ownerFullId in friendAvatarIds) continue
        attCount++
    }
    if (attCount <= maxAttachmentsPerAvatar) return 0

    scratch.ensureAttachmentRankBuffers(attachmentCount = attCount, candidateCount = totalCandidates)
    val indices = scratch.attCandidateIndices
    val owners = scratch.attOwnerIds
    val roots = scratch.attRootIds
    val riggedFlags = scratch.attRiggedFlags
    val radii = scratch.attRadii
    val keepFlags = scratch.attKeepFlags
    for (i in 0 until totalCandidates) {
        keepFlags[i] = true
    }
    var writeIdx = 0
    for (i in 0 until totalCandidates) {
        val c = candidates[i]
        val owner = c.ownerAvatar ?: continue
        if (owner.localId == selfLocalId) continue
        if (c.obj.localId == isolatedLocalId) continue
        val ownerFullId = owner.fullId
        if (ownerFullId != null && avatarOverrides[ownerFullId] == AvatarRenderOverride.ALWAYS_RENDER) continue
        if (alwaysShowFriends && ownerFullId != null && ownerFullId in friendAvatarIds) continue
        indices[writeIdx] = i
        owners[writeIdx] = owner.localId
        roots[writeIdx] = c.attachRoot?.localId ?: c.obj.localId
        riggedFlags[writeIdx] = isRiggedBodyAttachment(c.obj, isRiggedMesh)
        radii[writeIdx] = c.attachRoot?.let { attachmentSizeCullRadius(c.obj, it) } ?: worldObjectRadius(c.obj)
        writeIdx++
    }

    // Sort prim entries by (ownerId asc, rootId asc) so every linkset forms a contiguous span.
    for (i in 1 until attCount) {
        val idx = indices[i]
        val own = owners[i]
        val root = roots[i]
        val rig = riggedFlags[i]
        val rad = radii[i]
        var j = i - 1
        while (j >= 0) {
            val prevOwn = owners[j]
            val precedes = if (own != prevOwn) own < prevOwn else root < roots[j]
            if (!precedes) break
            indices[j + 1] = indices[j]
            owners[j + 1] = prevOwn
            roots[j + 1] = roots[j]
            riggedFlags[j + 1] = riggedFlags[j]
            radii[j + 1] = radii[j]
            j--
        }
        indices[j + 1] = idx
        owners[j + 1] = own
        roots[j + 1] = root
        riggedFlags[j + 1] = rig
        radii[j + 1] = rad
    }

    // Aggregate contiguous (ownerId, rootId) spans into atomic linkset groups.
    val groupOwnerIds = scratch.attGroupOwnerIds
    val groupRootIds = scratch.attGroupRootIds
    val groupRiggedFlags = scratch.attGroupRiggedFlags
    val groupRadii = scratch.attGroupRadii
    val groupPrimStarts = scratch.attGroupPrimStarts
    val groupPrimEnds = scratch.attGroupPrimEnds
    val groupOrder = scratch.attGroupOrder
    var groupCount = 0
    var p = 0
    while (p < attCount) {
        val own = owners[p]
        val root = roots[p]
        var anyRigged = riggedFlags[p]
        var maxRadius = radii[p]
        val spanStart = p
        p++
        while (p < attCount && owners[p] == own && roots[p] == root) {
            if (riggedFlags[p]) anyRigged = true
            if (radii[p] > maxRadius) maxRadius = radii[p]
            p++
        }
        groupOwnerIds[groupCount] = own
        groupRootIds[groupCount] = root
        groupRiggedFlags[groupCount] = anyRigged
        groupRadii[groupCount] = maxRadius
        groupPrimStarts[groupCount] = spanStart
        groupPrimEnds[groupCount] = p
        groupOrder[groupCount] = groupCount
        groupCount++
    }

    // Sort linkset groups by ownerId asc, then rigged desc, max prim radius desc, rootId asc.
    for (i in 1 until groupCount) {
        val g = groupOrder[i]
        val own = groupOwnerIds[g]
        val rig = groupRiggedFlags[g]
        val rad = groupRadii[g]
        val root = groupRootIds[g]
        var j = i - 1
        while (j >= 0) {
            val prevG = groupOrder[j]
            val prevOwn = groupOwnerIds[prevG]
            val precedes = if (own != prevOwn) {
                own < prevOwn
            } else {
                attachmentRanksAhead(rig, rad, root, groupRiggedFlags[prevG], groupRadii[prevG], groupRootIds[prevG])
            }
            if (!precedes) break
            groupOrder[j + 1] = prevG
            j--
        }
        groupOrder[j + 1] = g
    }

    var dropped = 0
    var currentOwner = Long.MIN_VALUE
    var keptForOwner = 0
    for (r in 0 until groupCount) {
        val g = groupOrder[r]
        val own = groupOwnerIds[g]
        if (own != currentOwner) {
            currentOwner = own
            keptForOwner = 0
        }
        if (keptForOwner < maxAttachmentsPerAvatar) {
            keptForOwner++
        } else {
            for (k in groupPrimStarts[g] until groupPrimEnds[g]) {
                keepFlags[indices[k]] = false
                dropped++
            }
        }
    }
    if (dropped > 0) {
        var outIdx = 0
        for (i in 0 until totalCandidates) {
            if (keepFlags[i]) {
                if (outIdx != i) {
                    candidates[outIdx] = candidates[i]
                }
                outIdx++
            }
        }
        while (candidates.size > outIdx) {
            val _ = candidates.removeAt(candidates.lastIndex)
        }
    }
    return dropped
}
