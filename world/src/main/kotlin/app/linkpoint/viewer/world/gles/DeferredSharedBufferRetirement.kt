package app.linkpoint.viewer.world.gles

import java.util.Collections
import java.util.IdentityHashMap

/**
 * Pure-JVM deferred active-set retirement helper for a single shared GPU buffer list (such as
 * `jellyDollSilhouetteBufs`), matching [app.linkpoint.viewer.world.BoundedGpuGeometryCache]'s
 * identity-backed `pendingRetirement` and `sweepPending` lifecycle.
 */
internal object DeferredSharedBufferRetirement {
    fun <F> newPendingSet(): MutableSet<F> = Collections.newSetFromMap(IdentityHashMap())

    inline fun <F> resolveOrUpload(
        current: List<F>?,
        pendingRetirement: MutableSet<F>,
        canReuse: (List<F>) -> Boolean,
        setCurrent: (List<F>?) -> Unit,
        upload: () -> List<F>,
    ): List<F> {
        if (current != null && canReuse(current)) {
            return current
        }
        if (current != null) {
            val _ = pendingRetirement.addAll(current)
            setCurrent(null)
        }
        val uploaded = upload()
        if (uploaded.isNotEmpty()) {
            for (face in uploaded) {
                val _ = pendingRetirement.remove(face)
            }
            setCurrent(uploaded)
        }
        return uploaded
    }

    inline fun <F> retireIfMatching(
        current: List<F>?,
        pendingRetirement: MutableSet<F>,
        predicate: (List<F>) -> Boolean,
        setCurrent: (List<F>?) -> Unit,
    ): Boolean {
        if (current == null || !predicate(current)) return false
        val _ = pendingRetirement.addAll(current)
        setCurrent(null)
        return true
    }

    inline fun <F> sweepPending(
        current: List<F>?,
        pendingRetirement: MutableSet<F>,
        activeFaces: Set<F>,
        destroyFace: (F) -> Unit,
    ): Int {
        if (pendingRetirement.isEmpty()) return 0
        val stillCached: MutableSet<F> = Collections.newSetFromMap(IdentityHashMap())
        if (current != null) {
            val _ = stillCached.addAll(current)
        }
        var destroyed = 0
        val it = pendingRetirement.iterator()
        while (it.hasNext()) {
            val face = it.next()
            if (face in stillCached) {
                it.remove()
                continue
            }
            if (face !in activeFaces) {
                it.remove()
                destroyFace(face)
                destroyed++
            }
        }
        return destroyed
    }

    fun <F> collectAll(
        current: List<F>?,
        pendingRetirement: Set<F>,
        out: MutableSet<F>,
    ) {
        if (current != null) {
            val _ = out.addAll(current)
        }
        val _ = out.addAll(pendingRetirement)
    }

    inline fun <F> clearWithoutDestroy(
        pendingRetirement: MutableSet<F>,
        setCurrent: (List<F>?) -> Unit,
    ) {
        setCurrent(null)
        pendingRetirement.clear()
    }

    inline fun <F> destroyAll(
        current: List<F>?,
        pendingRetirement: MutableSet<F>,
        setCurrent: (List<F>?) -> Unit,
        destroyFace: (F) -> Unit,
    ) {
        val allFaces: MutableSet<F> = Collections.newSetFromMap(IdentityHashMap())
        if (current != null) {
            val _ = allFaces.addAll(current)
        }
        val _ = allFaces.addAll(pendingRetirement)
        setCurrent(null)
        pendingRetirement.clear()
        for (face in allFaces) {
            destroyFace(face)
        }
    }
}
