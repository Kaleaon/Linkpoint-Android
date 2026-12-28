package app.linkpoint.viewer.world.shared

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
    val riggedFlags = scratch.attRiggedFlags
    val radii = scratch.attRadii
    for (k in 0 until count) {
        val c = candidates[startIndex + k]
        riggedFlags[k] = isRiggedBodyAttachment(c.obj, isRiggedMesh)
        radii[k] = c.attachRoot?.let { attachmentSizeCullRadius(c.obj, it) } ?: worldObjectRadius(c.obj)
    }
    // In-place insertion sort on small attachment lists (typical avatar has <= 38 attachments),
    // zero heap allocations, deterministic order: rigged first, then largest radius, then localId asc.
    for (i in 1 until count) {
        val cand = candidates[startIndex + i]
        val rig = riggedFlags[i]
        val rad = radii[i]
        val id = cand.obj.localId
        var j = i - 1
        while (j >= 0 && attachmentRanksAhead(rig, rad, id, riggedFlags[j], radii[j], candidates[startIndex + j].obj.localId)) {
            candidates[startIndex + j + 1] = candidates[startIndex + j]
            riggedFlags[j + 1] = riggedFlags[j]
            radii[j + 1] = radii[j]
            j--
        }
        candidates[startIndex + j + 1] = cand
        riggedFlags[j + 1] = rig
        radii[j + 1] = rad
    }
    val targetSize = startIndex + maxAttachmentsPerAvatar
    val dropped = candidates.size - targetSize
    while (candidates.size > targetSize) {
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
): Int {
    val totalCandidates = candidates.size
    if (totalCandidates <= maxAttachmentsPerAvatar) return 0
    var attCount = 0
    for (i in 0 until totalCandidates) {
        val c = candidates[i]
        val owner = c.ownerAvatar ?: continue
        if (owner.localId == selfLocalId) continue
        if (c.obj.localId == isolatedLocalId) continue
        if (alwaysShowFriends && owner.fullId != null && owner.fullId in friendAvatarIds) continue
        attCount++
    }
    if (attCount <= maxAttachmentsPerAvatar) return 0

    scratch.ensureAttachmentRankBuffers(attachmentCount = attCount, candidateCount = totalCandidates)
    val indices = scratch.attCandidateIndices
    val owners = scratch.attOwnerIds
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
        if (alwaysShowFriends && owner.fullId != null && owner.fullId in friendAvatarIds) continue
        indices[writeIdx] = i
        owners[writeIdx] = owner.localId
        riggedFlags[writeIdx] = isRiggedBodyAttachment(c.obj, isRiggedMesh)
        radii[writeIdx] = c.attachRoot?.let { attachmentSizeCullRadius(c.obj, it) } ?: worldObjectRadius(c.obj)
        writeIdx++
    }

    // In-place insertion sort grouped by ownerId asc, then rigged desc, radius desc, localId asc.
    for (i in 1 until attCount) {
        val idx = indices[i]
        val own = owners[i]
        val rig = riggedFlags[i]
        val rad = radii[i]
        val id = candidates[idx].obj.localId
        var j = i - 1
        while (j >= 0) {
            val prevOwn = owners[j]
            val precedes = if (own != prevOwn) {
                own < prevOwn
            } else {
                attachmentRanksAhead(rig, rad, id, riggedFlags[j], radii[j], candidates[indices[j]].obj.localId)
            }
            if (!precedes) break
            indices[j + 1] = indices[j]
            owners[j + 1] = prevOwn
            riggedFlags[j + 1] = riggedFlags[j]
            radii[j + 1] = radii[j]
            j--
        }
        indices[j + 1] = idx
        owners[j + 1] = own
        riggedFlags[j + 1] = rig
        radii[j + 1] = rad
    }

    var dropped = 0
    var currentOwner = Long.MIN_VALUE
    var keptForOwner = 0
    for (k in 0 until attCount) {
        val own = owners[k]
        if (own != currentOwner) {
            currentOwner = own
            keptForOwner = 0
        }
        if (keptForOwner < maxAttachmentsPerAvatar) {
            keptForOwner++
        } else {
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
