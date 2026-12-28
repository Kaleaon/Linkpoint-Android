package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SimObject
import java.util.UUID

/**
 * Zero-allocation per-avatar attachment capper used by [SharedSceneCuller] across both Filament
 * and OpenGL ES backends.
 *
 * Keeps at most [maxAttachmentsPerAvatar] attachments per non-exempt remote avatar, prioritizing:
 * 1. Rigged mesh attachments over unrigged attachments.
 * 2. Larger bounding radius ([SharedSceneCuller.attachmentSizeCullRadius]) over smaller ones.
 * 3. Lower `localId` as a deterministic tie-breaker.
 *
 * Self-avatar attachments, isolated debug objects, and friends (when [alwaysShowFriends] is true)
 * are always exempt.
 */
internal object SharedSceneAttachmentCapper {
    fun apply(
        candidates: ArrayList<SceneDrawCandidate>,
        maxAttachmentsPerAvatar: Int,
        selfLocalId: Long?,
        isolatedLocalId: Long?,
        alwaysShowFriends: Boolean,
        friendAvatarIds: Set<UUID>,
        isRiggedAttachment: (SimObject) -> Boolean,
        scratch: SharedSceneCuller.Scratch,
    ): Int {
        if (maxAttachmentsPerAvatar <= 0 ||
            maxAttachmentsPerAvatar == RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR ||
            candidates.isEmpty()
        ) {
            return 0
        }
        var attachCount = 0
        for (i in 0 until candidates.size) {
            val c = candidates[i]
            val owner = c.ownerAvatar ?: continue
            if (c.attachRoot == null) continue
            if (owner.localId == selfLocalId) continue
            if (isolatedLocalId == c.obj.localId) continue
            if (alwaysShowFriends && owner.fullId != null && owner.fullId in friendAvatarIds) continue
            attachCount++
        }
        if (attachCount <= maxAttachmentsPerAvatar) return 0

        scratch.ensureAttachCapBuffers(attachCount, candidates.size)
        val indices = scratch.attachCapIndices
        val owners = scratch.attachCapOwnerIds
        val rigged = scratch.attachCapRigged
        val radii = scratch.attachCapRadii
        val localIds = scratch.attachCapLocalIds
        var n = 0
        for (i in 0 until candidates.size) {
            val c = candidates[i]
            val owner = c.ownerAvatar ?: continue
            val attachRoot = c.attachRoot ?: continue
            if (owner.localId == selfLocalId) continue
            if (isolatedLocalId == c.obj.localId) continue
            if (alwaysShowFriends && owner.fullId != null && owner.fullId in friendAvatarIds) continue
            indices[n] = i
            owners[n] = owner.localId
            rigged[n] = isRiggedAttachment(c.obj)
            radii[n] = SharedSceneCuller.attachmentSizeCullRadius(c.obj, attachRoot)
            localIds[n] = c.obj.localId
            n++
        }

        // In-place heapsort by (ownerLocalId ASC, rigged DESC, radius DESC, localId ASC).
        fun isHigherPriorityThan(a: Int, b: Int): Boolean {
            val oa = owners[a]
            val ob = owners[b]
            if (oa != ob) return oa < ob
            val ra = rigged[a]
            val rb = rigged[b]
            if (ra != rb) return ra
            val radA = radii[a]
            val radB = radii[b]
            if (radA != radB) return radA > radB
            return localIds[a] < localIds[b]
        }

        fun swap(a: Int, b: Int) {
            val ti = indices[a]
            indices[a] = indices[b]
            indices[b] = ti
            val to = owners[a]
            owners[a] = owners[b]
            owners[b] = to
            val tr = rigged[a]
            rigged[a] = rigged[b]
            rigged[b] = tr
            val trad = radii[a]
            radii[a] = radii[b]
            radii[b] = trad
            val tl = localIds[a]
            localIds[a] = localIds[b]
            localIds[b] = tl
        }

        fun siftDown(start: Int, end: Int) {
            var root = start
            while (true) {
                val left = (root shl 1) + 1
                if (left > end) break
                var largest = root
                // Max-heap on reverse order so ascending heapsort places higher-priority items first.
                if (isHigherPriorityThan(largest, left)) largest = left
                val right = left + 1
                if (right <= end && isHigherPriorityThan(largest, right)) largest = right
                if (largest == root) break
                swap(root, largest)
                root = largest
            }
        }

        for (start in (n - 2) / 2 downTo 0) {
            siftDown(start, n - 1)
        }
        for (end in n - 1 downTo 1) {
            swap(0, end)
            siftDown(0, end - 1)
        }

        val droppedFlags = scratch.attachCapDroppedFlags
        for (i in 0 until candidates.size) {
            droppedFlags[i] = false
        }
        var dropped = 0
        var currentOwner = Long.MIN_VALUE
        var keptForOwner = 0
        for (i in 0 until n) {
            val ownerId = owners[i]
            if (ownerId != currentOwner) {
                currentOwner = ownerId
                keptForOwner = 0
            }
            if (keptForOwner < maxAttachmentsPerAvatar) {
                keptForOwner++
            } else {
                droppedFlags[indices[i]] = true
                dropped++
            }
        }
        if (dropped == 0) return 0

        var writeIdx = 0
        for (readIdx in 0 until candidates.size) {
            if (!droppedFlags[readIdx]) {
                if (writeIdx != readIdx) {
                    candidates[writeIdx] = candidates[readIdx]
                }
                writeIdx++
            }
        }
        for (i in candidates.size - 1 downTo writeIdx) {
            val _ = candidates.removeAt(i)
        }
        return dropped
    }
}
