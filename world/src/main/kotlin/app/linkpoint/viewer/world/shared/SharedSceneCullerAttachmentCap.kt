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
    val primGroupIndices = scratch.attPrimGroupIndices
    val groupRootIds = scratch.attGroupRootIds
    val groupRiggedFlags = scratch.attGroupRiggedFlags
    val groupMaxRadii = scratch.attGroupMaxRadii
    val groupOrder = scratch.attGroupOrder
    val groupKeepFlags = scratch.attGroupKeepFlags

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
            groupIdx = groupCount++
            groupRootIds[groupIdx] = rootId
            groupRiggedFlags[groupIdx] = rigged
            groupMaxRadii[groupIdx] = radius
            groupOrder[groupIdx] = groupIdx
        } else {
            if (rigged) groupRiggedFlags[groupIdx] = true
            if (radius > groupMaxRadii[groupIdx]) groupMaxRadii[groupIdx] = radius
        }
        primGroupIndices[k] = groupIdx
    }
    if (groupCount <= maxAttachmentsPerAvatar) return 0

    // In-place insertion sort on linkset groups (typical avatar has <= 38 worn attachments),
    // zero heap allocations, deterministic order: rigged first, then largest max prim radius, then attachRoot.localId asc.
    for (i in 1 until groupCount) {
        val gIdx = groupOrder[i]
        val rig = groupRiggedFlags[gIdx]
        val rad = groupMaxRadii[gIdx]
        val rootId = groupRootIds[gIdx]
        var j = i - 1
        while (j >= 0) {
            val prevG = groupOrder[j]
            if (!attachmentRanksAhead(rig, rad, rootId, groupRiggedFlags[prevG], groupMaxRadii[prevG], groupRootIds[prevG])) {
                break
            }
            groupOrder[j + 1] = prevG
            j--
        }
        groupOrder[j + 1] = gIdx
    }

    for (rank in 0 until maxAttachmentsPerAvatar) {
        groupKeepFlags[groupOrder[rank]] = true
    }
    for (rank in maxAttachmentsPerAvatar until groupCount) {
        groupKeepFlags[groupOrder[rank]] = false
    }

    var outIdx = startIndex
    var dropped = 0
    for (k in 0 until count) {
        if (groupKeepFlags[primGroupIndices[k]]) {
            if (outIdx != startIndex + k) {
                candidates[outIdx] = candidates[startIndex + k]
            }
            outIdx++
        } else {
            dropped++
        }
    }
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
    avatarOverrides: Map<UUID, AvatarRenderOverride> = emptyMap(),
    maxAttachmentsPerAvatar: Int,
    isRiggedMesh: (UUID) -> Boolean,
    scratch: SharedSceneCuller.Scratch,
): Int {
    val totalCandidates = candidates.size
    if (totalCandidates <= maxAttachmentsPerAvatar) return 0
    var attCount = 0
    for (i in 0 until totalCandidates) {
        val c = candidates[i]
        val owner = c.ownerAvatar ?: continue
        if (owner.localId == selfLocalId) continue
        if (c.obj.localId == isolatedLocalId) continue
        if (owner.fullId != null && avatarOverrides[owner.fullId] == AvatarRenderOverride.ALWAYS_RENDER) continue
        if (alwaysShowFriends && owner.fullId != null && owner.fullId in friendAvatarIds) continue
        attCount++
    }
    if (attCount <= maxAttachmentsPerAvatar) return 0

    scratch.ensureAttachmentRankBuffers(attachmentCount = attCount, candidateCount = totalCandidates)
    val indices = scratch.attCandidateIndices
    val owners = scratch.attOwnerIds
    val rootIds = scratch.attRootIds
    val riggedFlags = scratch.attRiggedFlags
    val radii = scratch.attRadii
    val primGroupIndices = scratch.attPrimGroupIndices
    val groupOwnerIds = scratch.attGroupOwnerIds
    val groupRootIds = scratch.attGroupRootIds
    val groupRiggedFlags = scratch.attGroupRiggedFlags
    val groupMaxRadii = scratch.attGroupMaxRadii
    val groupOrder = scratch.attGroupOrder
    val groupKeepFlags = scratch.attGroupKeepFlags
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
        if (owner.fullId != null && avatarOverrides[owner.fullId] == AvatarRenderOverride.ALWAYS_RENDER) continue
        if (alwaysShowFriends && owner.fullId != null && owner.fullId in friendAvatarIds) continue
        indices[writeIdx] = i
        owners[writeIdx] = owner.localId
        rootIds[writeIdx] = c.attachRoot?.localId ?: c.obj.localId
        riggedFlags[writeIdx] = isRiggedBodyAttachment(c.obj, isRiggedMesh)
        radii[writeIdx] = c.attachRoot?.let { attachmentSizeCullRadius(c.obj, it) } ?: worldObjectRadius(c.obj)
        writeIdx++
    }

    // In-place insertion sort grouped by (ownerId asc, attachRoot.localId asc) so each linkset is contiguous.
    for (i in 1 until attCount) {
        val idx = indices[i]
        val own = owners[i]
        val rootId = rootIds[i]
        val rig = riggedFlags[i]
        val rad = radii[i]
        var j = i - 1
        while (j >= 0) {
            val prevOwn = owners[j]
            val prevRoot = rootIds[j]
            val precedes = if (own != prevOwn) {
                own < prevOwn
            } else {
                rootId < prevRoot
            }
            if (!precedes) break
            indices[j + 1] = indices[j]
            owners[j + 1] = prevOwn
            rootIds[j + 1] = prevRoot
            riggedFlags[j + 1] = riggedFlags[j]
            radii[j + 1] = radii[j]
            j--
        }
        indices[j + 1] = idx
        owners[j + 1] = own
        rootIds[j + 1] = rootId
        riggedFlags[j + 1] = rig
        radii[j + 1] = rad
    }

    // Collapse contiguous (ownerId, attachRoot.localId) runs into atomic linkset groups.
    var groupCount = 0
    for (k in 0 until attCount) {
        val own = owners[k]
        val rootId = rootIds[k]
        val rig = riggedFlags[k]
        val rad = radii[k]
        val groupIdx = if (groupCount == 0 || groupOwnerIds[groupCount - 1] != own || groupRootIds[groupCount - 1] != rootId) {
            val g = groupCount++
            groupOwnerIds[g] = own
            groupRootIds[g] = rootId
            groupRiggedFlags[g] = rig
            groupMaxRadii[g] = rad
            groupOrder[g] = g
            g
        } else {
            val g = groupCount - 1
            if (rig) groupRiggedFlags[g] = true
            if (rad > groupMaxRadii[g]) groupMaxRadii[g] = rad
            g
        }
        primGroupIndices[k] = groupIdx
    }

    // Rank each owner's linkset groups independently and keep up to maxAttachmentsPerAvatar complete linksets.
    var ownerGroupStart = 0
    while (ownerGroupStart < groupCount) {
        val own = groupOwnerIds[ownerGroupStart]
        var ownerGroupEnd = ownerGroupStart + 1
        while (ownerGroupEnd < groupCount && groupOwnerIds[ownerGroupEnd] == own) {
            ownerGroupEnd++
        }
        val ownerGroupCount = ownerGroupEnd - ownerGroupStart
        if (ownerGroupCount <= maxAttachmentsPerAvatar) {
            for (g in ownerGroupStart until ownerGroupEnd) {
                groupKeepFlags[g] = true
            }
        } else {
            for (i in ownerGroupStart + 1 until ownerGroupEnd) {
                val gIdx = groupOrder[i]
                val rig = groupRiggedFlags[gIdx]
                val rad = groupMaxRadii[gIdx]
                val rootId = groupRootIds[gIdx]
                var j = i - 1
                while (j >= ownerGroupStart) {
                    val prevG = groupOrder[j]
                    if (!attachmentRanksAhead(rig, rad, rootId, groupRiggedFlags[prevG], groupMaxRadii[prevG], groupRootIds[prevG])) {
                        break
                    }
                    groupOrder[j + 1] = prevG
                    j--
                }
                groupOrder[j + 1] = gIdx
            }
            val keepEnd = ownerGroupStart + maxAttachmentsPerAvatar
            for (i in ownerGroupStart until keepEnd) {
                groupKeepFlags[groupOrder[i]] = true
            }
            for (i in keepEnd until ownerGroupEnd) {
                groupKeepFlags[groupOrder[i]] = false
            }
        }
        ownerGroupStart = ownerGroupEnd
    }

    var dropped = 0
    for (k in 0 until attCount) {
        if (!groupKeepFlags[primGroupIndices[k]]) {
            keepFlags[indices[k]] = false
            dropped++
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
