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

/**
 * Collects all non-zero native material handles retained directly in [retainedMaterials] as well as
 * all handles bound to live Filament renderables in [entities] across every primitive slot.
 */
internal fun <M> collectRetainedAndRenderableMaterialHandles(
    retainedMaterials: Iterable<M>,
    entities: Iterable<Int>,
    out: MutableSet<Long>,
    materialNativeObjectOf: (M) -> Long,
    instanceOf: (Int) -> Int,
    primitiveCountOf: (Int) -> Int,
    materialHandleAt: (Int, Int) -> Long,
) {
    for (material in retainedMaterials) {
        val handle = materialNativeObjectOf(material)
        if (handle != 0L) {
            out += handle
        }
    }
    collectActiveRenderableMaterialHandles(
        entities = entities,
        out = out,
        instanceOf = instanceOf,
        primitiveCountOf = primitiveCountOf,
        materialHandleAt = materialHandleAt,
    )
}
