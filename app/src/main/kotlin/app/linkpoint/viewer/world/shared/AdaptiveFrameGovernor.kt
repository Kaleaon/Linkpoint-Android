package app.linkpoint.viewer.world.shared

/**
 * Closed-loop adaptive frame-time governor targeting 60 FPS (or 30 FPS when Battery Saver is active)
 * across both OpenGL ES and Filament rendering backends.
 *
 * Uses rolling frame duration EMA with asymmetric hysteresis so dense clubs/regions gracefully tighten
 * per-frame upload milliseconds, object build bursts, distant particle budgets, LOD factor, and
 * distant J2K wavelet discard bias before dropping frames—and cleanly restore full quality when
 * GPU/CPU headroom returns.
 */
class AdaptiveFrameGovernor(
    private val stepDownThresholdFrames: Int = DEFAULT_STEP_DOWN_FRAMES,
    private val stepUpThresholdFrames: Int = DEFAULT_STEP_UP_FRAMES,
) {
    enum class BudgetTier(val level: Int, val label: String) {
        FULL(0, "Full"),
        BALANCED(1, "Balanced"),
        CONSERVE(2, "Conserve"),
    }

    data class BudgetSnapshot(
        val tier: BudgetTier,
        val emaFrameTimeMs: Float,
        val targetFrameTimeMs: Float,
        val uploadTimeBudgetNs: Long,
        val maxUploadsPerFrame: Int,
        val maxPreloadUploadsPerFrame: Int,
        val maxUploadBytesPerFrame: Long,
        val maxCreatePerSync: Int,
        val lodScaleMultiplier: Float,
        val maxParticles: Int,
        val particleStepDivisor: Int,
        val distantDiscardBoost: Int,
        val preferCompactOpaqueRgb565: Boolean,
        val predictivePreloadsAllowed: Boolean,
    )

    private var currentTier: BudgetTier = BudgetTier.FULL
    private var emaFrameMs: Float = 16.0f
    private var overloadedFrames: Int = 0
    private var healthyFrames: Int = 0
    @Volatile var currentSnapshot: BudgetSnapshot = snapshotFor(BudgetTier.FULL, 16.0f, 16.67f)
        private set

    fun reset() {
        currentTier = BudgetTier.FULL
        emaFrameMs = 16.0f
        overloadedFrames = 0
        healthyFrames = 0
        currentSnapshot = snapshotFor(BudgetTier.FULL, 16.0f, 16.67f)
    }

    /**
     * Record the latest measured frame interval (nanoseconds) against [targetFps] and return the
     * resolved [BudgetSnapshot] for the upcoming frame.
     */
    fun recordFrameTimeNanos(
        frameDurationNanos: Long,
        targetFps: Float,
        batterySaverEnabled: Boolean,
    ): BudgetSnapshot {
        val safeTargetFps = targetFps.coerceIn(24f, 144f)
        val targetMs = 1000f / safeTargetFps
        if (frameDurationNanos in 1L..250_000_000L) {
            val sampleMs = frameDurationNanos / 1_000_000f
            emaFrameMs = emaFrameMs * (1f - EMA_ALPHA) + sampleMs * EMA_ALPHA
        }

        if (batterySaverEnabled) {
            // In Battery Saver mode, force CONSERVE upload/particle/mip budgets immediately.
            currentTier = BudgetTier.CONSERVE
            overloadedFrames = 0
            healthyFrames = 0
            val snap = snapshotFor(currentTier, emaFrameMs, targetMs)
            currentSnapshot = snap
            return snap
        }

        val pressureThresholdMs = targetMs * PRESSURE_RATIO
        val relaxThresholdMs = targetMs * RELAX_RATIO

        if (emaFrameMs > pressureThresholdMs) {
            overloadedFrames++
            healthyFrames = 0
            if (overloadedFrames >= stepDownThresholdFrames && currentTier != BudgetTier.CONSERVE) {
                currentTier = if (currentTier == BudgetTier.FULL) BudgetTier.BALANCED else BudgetTier.CONSERVE
                overloadedFrames = 0
            }
        } else if (emaFrameMs < relaxThresholdMs) {
            healthyFrames++
            overloadedFrames = 0
            if (healthyFrames >= stepUpThresholdFrames && currentTier != BudgetTier.FULL) {
                currentTier = if (currentTier == BudgetTier.CONSERVE) BudgetTier.BALANCED else BudgetTier.FULL
                healthyFrames = 0
            }
        } else {
            overloadedFrames = (overloadedFrames - 1).coerceAtLeast(0)
            healthyFrames = (healthyFrames - 1).coerceAtLeast(0)
        }

        val snap = snapshotFor(currentTier, emaFrameMs, targetMs)
        currentSnapshot = snap
        return snap
    }

    private fun snapshotFor(tier: BudgetTier, emaMs: Float, targetMs: Float): BudgetSnapshot = when (tier) {
        BudgetTier.FULL -> BudgetSnapshot(
            tier = tier,
            emaFrameTimeMs = emaMs,
            targetFrameTimeMs = targetMs,
            uploadTimeBudgetNs = 4_000_000L,
            maxUploadsPerFrame = 8,
            maxPreloadUploadsPerFrame = 4,
            maxUploadBytesPerFrame = 4L * 1024L * 1024L,
            maxCreatePerSync = 28,
            lodScaleMultiplier = 1.0f,
            maxParticles = 1536,
            particleStepDivisor = 1,
            distantDiscardBoost = 0,
            preferCompactOpaqueRgb565 = false,
            predictivePreloadsAllowed = true,
        )
        BudgetTier.BALANCED -> BudgetSnapshot(
            tier = tier,
            emaFrameTimeMs = emaMs,
            targetFrameTimeMs = targetMs,
            uploadTimeBudgetNs = 1_800_000L,
            maxUploadsPerFrame = 4,
            maxPreloadUploadsPerFrame = 2,
            maxUploadBytesPerFrame = 2L * 1024L * 1024L,
            maxCreatePerSync = 14,
            lodScaleMultiplier = 0.84f,
            maxParticles = 768,
            particleStepDivisor = 2,
            distantDiscardBoost = 1,
            preferCompactOpaqueRgb565 = false,
            predictivePreloadsAllowed = true,
        )
        BudgetTier.CONSERVE -> BudgetSnapshot(
            tier = tier,
            emaFrameTimeMs = emaMs,
            targetFrameTimeMs = targetMs,
            uploadTimeBudgetNs = 900_000L,
            maxUploadsPerFrame = 2,
            maxPreloadUploadsPerFrame = 0,
            maxUploadBytesPerFrame = 1L * 1024L * 1024L,
            maxCreatePerSync = 8,
            lodScaleMultiplier = 0.68f,
            maxParticles = 384,
            particleStepDivisor = 3,
            distantDiscardBoost = 2,
            preferCompactOpaqueRgb565 = true,
            predictivePreloadsAllowed = false,
        )
    }

    companion object {
        const val EMA_ALPHA = 0.14f
        const val PRESSURE_RATIO = 1.08f
        const val RELAX_RATIO = 0.78f
        const val DEFAULT_STEP_DOWN_FRAMES = 10
        const val DEFAULT_STEP_UP_FRAMES = 45
    }
}
