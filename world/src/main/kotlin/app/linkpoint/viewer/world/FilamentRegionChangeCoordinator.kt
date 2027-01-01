package app.linkpoint.viewer.world

/**
 * Pure-Kotlin coordinator that orders Filament region-crossing cleanup strictly **before**
 * `syncObjects` allocates the destination region's entities, meshes, and textures.
 *
 * On Second Life / OpenSim border crossings and teleports, `localId` values are per-region and
 * frequently collide with the prior region. Destroying departed-region drawn entities, neighbor
 * entities, static batches, and fade state before running `evictInactiveCachesOnRegionChange()`
 * ensures prior-region `GpuFace`s and textures are no longer pinned by active-set collectors and
 * are reclaimed immediately — preventing SwiftShader native OOM / `status -1` crashes across
 * consecutive border crossings.
 */
internal object FilamentRegionChangeCoordinator {
    fun handleRegionChangeBeforeSync(
        previousRegionHandle: Long,
        newRegionHandle: Long,
        isSoftwareGlRenderer: Boolean,
        updateRegionHandle: (Long) -> Unit,
        resetFadeState: () -> Unit,
        onDepartingRegionResetState: () -> Unit,
        destroyPriorRegionEntities: () -> Unit,
        evictInactiveCaches: () -> Unit,
        scheduleReclaimMemorySkipFrame: () -> Unit,
        markForceSync: () -> Unit,
    ): Boolean {
        if (newRegionHandle == previousRegionHandle) return false
        updateRegionHandle(newRegionHandle)
        resetFadeState()
        if (previousRegionHandle != 0L) {
            onDepartingRegionResetState()
            destroyPriorRegionEntities()
            evictInactiveCaches()
            if (isSoftwareGlRenderer) {
                scheduleReclaimMemorySkipFrame()
            }
            markForceSync()
        }
        return true
    }
}
