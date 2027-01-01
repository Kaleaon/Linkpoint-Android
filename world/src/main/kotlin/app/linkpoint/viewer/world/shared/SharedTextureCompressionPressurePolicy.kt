package app.linkpoint.viewer.world.shared

/**
 * Shared VRAM and thermal/frame pressure policy used by both Filament
 * ([app.linkpoint.viewer.world.GpuTextures]) and OpenGL ES
 * ([app.linkpoint.viewer.world.gles.GlesTextureCache]) to decide when new world diffuse uploads
 * should step down to high-compression ASTC 8x8.
 */
internal object SharedTextureCompressionPressurePolicy {
    /**
     * Returns `true` when VRAM utilization (>= 75% of [budgetBytes]) or thermal/frame pressure
     * ([AdaptiveFrameGovernor.BudgetSnapshot.preferCompactOpaqueRgb565] or [BudgetTier.CONSERVE])
     * is elevated and new world diffuse uploads should step down to ASTC 8x8.
     */
    fun isVramOrThermalPressureElevated(
        textureBytesUsed: Long,
        budgetBytes: Long,
        budget: AdaptiveFrameGovernor.BudgetSnapshot?,
    ): Boolean {
        if (budget?.preferCompactOpaqueRgb565 == true || budget?.tier == BudgetTier.CONSERVE) {
            return true
        }
        if (budgetBytes > 0L && textureBytesUsed >= (budgetBytes * 3L) / 4L) {
            return true
        }
        return false
    }
}
