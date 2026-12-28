package app.linkpoint.viewer.world

/**
 * Collects all non-zero native [com.google.android.filament.MaterialInstance] handles bound to
 * live Filament renderables in [entities] across every primitive slot.
 */
internal fun collectActiveRenderableMaterialHandles(
    entities: Iterable<Int>,
    out: MutableSet<Long>,
    instanceOf: (Int) -> Int,
    primitiveCountOf: (Int) -> Int,
    materialHandleAt: (Int, Int) -> Long,
) {
    for (entity in entities) {
        val ri = instanceOf(entity)
        if (ri == 0) continue
        val primCount = primitiveCountOf(ri)
        for (i in 0 until primCount) {
            val handle = materialHandleAt(ri, i)
            if (handle != 0L) {
                out += handle
            }
        }
    }
}
