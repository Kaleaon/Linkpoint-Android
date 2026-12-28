package app.linkpoint.core.scene

import app.linkpoint.core.scene.SceneStore.MotionDirtyBatch

/** Bounded per-renderer motion notification queue used by SceneStore. */
internal class BoundedMotionQueue(private val maxIds: Int) {
    private val lock = Any()
    private val ids = HashSet<Long>()
    private var overflowed = false

    fun addAll(movedIds: List<Long>) {
        if (movedIds.isEmpty()) return
        synchronized(lock) {
            if (overflowed) return
            for (i in 0 until movedIds.size) {
                ids.add(movedIds[i])
                if (ids.size > maxIds) {
                    ids.clear()
                    overflowed = true
                    return
                }
            }
        }
    }

    fun drain(): MotionDirtyBatch = synchronized(lock) {
        if (overflowed) {
            overflowed = false
            ids.clear()
            return MotionDirtyBatch.OVERFLOW
        }
        if (ids.isEmpty()) return MotionDirtyBatch.EMPTY
        val out = LongArray(ids.size)
        var idx = 0
        for (id in ids) out[idx++] = id
        ids.clear()
        MotionDirtyBatch(out, overflowed = false)
    }

    fun clear() = synchronized(lock) {
        ids.clear()
        overflowed = false
    }
}
