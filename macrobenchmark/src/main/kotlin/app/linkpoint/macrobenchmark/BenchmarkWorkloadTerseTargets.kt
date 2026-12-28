package app.linkpoint.macrobenchmark

import app.linkpoint.core.scene.Vec3

internal data class DynamicMotionTarget(
    val localId: Long,
    val basePosition: Vec3,
    val isAvatar: Boolean,
    val phaseOffset: Double,
)

internal const val MAX_FALLBACK_TERSE_TARGETS: Int = 8

internal fun recordFallbackTerseTarget(
    candidates: MutableList<DynamicMotionTarget>,
    localId: Long,
    basePosition: Vec3,
    index: Int,
    maxCandidates: Int = MAX_FALLBACK_TERSE_TARGETS,
) {
    if (candidates.size < maxCandidates) {
        val _ = candidates.add(
            DynamicMotionTarget(
                localId = localId,
                basePosition = basePosition,
                isAvatar = false,
                phaseOffset = index.toDouble() * 0.55,
            ),
        )
    }
}

internal fun resolveTerseMotionTargets(
    terseUpdateIntervalMs: Long,
    primaryTargets: List<DynamicMotionTarget>,
    fallbackCandidates: List<DynamicMotionTarget>,
    maxFallbackTargets: Int = MAX_FALLBACK_TERSE_TARGETS,
): List<DynamicMotionTarget> {
    if (terseUpdateIntervalMs <= 0L) return emptyList()
    if (primaryTargets.isNotEmpty()) return primaryTargets
    return fallbackCandidates.take(maxFallbackTargets.coerceAtLeast(0))
}
