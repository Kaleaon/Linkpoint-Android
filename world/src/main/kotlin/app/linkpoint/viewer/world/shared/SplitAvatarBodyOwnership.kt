package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.AvatarBodyMesh

/**
 * Result of assembling a classic system avatar body with split GPU buffer ownership:
 * dedicated morphed faces (`FACE_HEAD_LOWER`, `FACE_HEAD_UPPER`, `FACE_EYES`) paired with
 * shared neutral unmorphed faces (`FACE_UPPER`, `FACE_LOWER`) borrowed from `riggedMeshCache`.
 */
internal data class SplitAvatarBodyAssembly<T>(
    val faces: List<T>,
    val ownedFaces: BooleanArray,
)

/**
 * Pure-JVM helpers for split classic avatar body buffer sharing, per-face ownership accounting,
 * and remote morphed avatar downgrade on `trimMemory`.
 */
internal object SplitAvatarBodyOwnership {
    /**
     * Assemble a 5-face classic avatar body from [sharedNeutralFaces] (borrowing `FACE_UPPER` and
     * `FACE_LOWER`) and [dedicatedMorphableFaces] (owning `FACE_HEAD_LOWER`, `FACE_HEAD_UPPER`,
     * `FACE_EYES`) while preserving exact Second Life face ordering.
     */
    fun <T> assembleSplitBody(
        sharedNeutralFaces: List<T>,
        dedicatedMorphableFaces: List<T>,
        faceIndexOf: (T) -> Int,
    ): SplitAvatarBodyAssembly<T>? {
        if (sharedNeutralFaces.isEmpty() || dedicatedMorphableFaces.isEmpty()) return null
        val assembled = ArrayList<T>(sharedNeutralFaces.size)
        val owned = ArrayList<Boolean>(sharedNeutralFaces.size)
        var dedicatedCursor = 0
        for (i in sharedNeutralFaces.indices) {
            val sharedFace = sharedNeutralFaces[i]
            val fIdx = faceIndexOf(sharedFace)
            if (AvatarBodyMesh.isMorphableFaceIndex(fIdx)) {
                val dedicated = dedicatedMorphableFaces.firstOrNull { faceIndexOf(it) == fIdx }
                    ?: dedicatedMorphableFaces.getOrNull(dedicatedCursor)
                    ?: return null
                dedicatedCursor++
                assembled += dedicated
                owned += true
            } else {
                assembled += sharedFace
                owned += false
            }
        }
        val ownedMask = BooleanArray(owned.size) { owned[it] }
        return SplitAvatarBodyAssembly(faces = assembled, ownedFaces = ownedMask)
    }

    /**
     * Returns whether a drawn entry owns face [index] given its optional per-face [ownedFaces]
     * mask and fallback whole-object [ownsFaces] flag.
     */
    fun ownsFace(
        index: Int,
        ownsFaces: Boolean,
        ownedFaces: BooleanArray?,
    ): Boolean = if (ownedFaces != null) {
        index in ownedFaces.indices && ownedFaces[index]
    } else {
        ownsFaces
    }

    /** Returns `true` when at least one face in [faceCount] is owned by the drawn entry. */
    fun hasOwnedFaces(
        faceCount: Int,
        ownsFaces: Boolean,
        ownedFaces: BooleanArray?,
    ): Boolean {
        if (faceCount <= 0) return false
        if (ownedFaces == null) return ownsFaces
        val limit = minOf(faceCount, ownedFaces.size)
        for (i in 0 until limit) {
            if (ownedFaces[i]) return true
        }
        return false
    }

    /** Sum estimated GPU bytes across only the faces owned by a drawn entry. */
    inline fun <T> computeOwnedGeometryBytes(
        faces: List<T>,
        ownsFaces: Boolean,
        ownedFaces: BooleanArray?,
        estimatedBytesOf: (T) -> Long,
    ): Long {
        if (ownedFaces == null && !ownsFaces) return 0L
        var total = 0L
        for (i in faces.indices) {
            if (ownsFace(i, ownsFaces, ownedFaces)) {
                total += estimatedBytesOf(faces[i])
            }
        }
        return total
    }

    /**
     * Downgrade all non-self GPU-skinned remote morphed avatar bodies in [drawn] during
     * `drainPendingTrim`, invoking [downgradeEntry] for each eligible entry and returning the
     * number of downgraded remote avatars.
     */
    inline fun <D> downgradeRemoteMorphedAvatars(
        drawn: MutableMap<Long, D>,
        isEligibleForDowngrade: (D) -> Boolean,
        downgradeEntry: (localId: Long, current: D) -> Boolean,
    ): Int {
        var downgraded = 0
        val candidateIds = ArrayList<Long>()
        for ((localId, entry) in drawn.entries) {
            if (isEligibleForDowngrade(entry)) {
                candidateIds += localId
            }
        }
        for (i in candidateIds.indices) {
            val localId = candidateIds[i]
            val current = drawn[localId] ?: continue
            if (downgradeEntry(localId, current)) {
                downgraded++
            }
        }
        return downgraded
    }
}

/**
 * Thread-safe incremental tracker for owned (unshared) GPU geometry bytes on drawn objects,
 * matching [app.linkpoint.viewer.world.gles.GlesOwnedGeometryTracker] for Filament residency reporting.
 */
internal class OwnedDrawnGeometryTracker {
    @Volatile
    var totalBytes: Long = 0L
        private set

    fun onReplace(
        oldBytes: Long,
        newBytes: Long,
    ) {
        totalBytes = (totalBytes - oldBytes + newBytes).coerceAtLeast(0L)
    }

    fun onRemove(removedBytes: Long) {
        if (removedBytes <= 0L) return
        totalBytes = (totalBytes - removedBytes).coerceAtLeast(0L)
    }

    fun clear() {
        totalBytes = 0L
    }
}
