package app.linkpoint.viewer

import app.linkpoint.core.benchmark.CanonicalWorkloadTier

/**
 * Pure-Kotlin border-crossing budget validation, handoff evaluation, and mode-scoped progress
 * artifact naming policy shared by `MultiTeleportPssSoakInstrumentationTest`,
 * `ThermalStabilityInstrumentationTest`, and JVM unit tests.
 *
 * Keeps protocol/circuit handoff budget enforcement (`workloadTier.crossingBudgetMs`, 12,000 ms
 * for the canonical `region-crossing` tier) decoupled from SwiftShader asset-decode settling
 * deadlines governed by [RegionSettlePolicy].
 */
object RegionCrossingPolicy {
    data class HandoffEvaluation(
        val withinBudget: Boolean,
        val elapsedMs: Long,
        val budgetMs: Long,
        val failureMessage: String?,
    )

    fun resolveCrossingBudgetMs(tier: CanonicalWorkloadTier): Long {
        require(tier.crossingBudgetMs > 0L) {
            "Canonical workload tier '${tier.id}' must define a positive crossingBudgetMs " +
                "(was ${tier.crossingBudgetMs})"
        }
        return tier.crossingBudgetMs
    }

    fun evaluateHandoffDuration(
        elapsedMs: Long,
        tier: CanonicalWorkloadTier,
        backendName: String,
        targetRegionName: String,
        contextLabel: String = "",
    ): HandoffEvaluation = evaluateHandoffDuration(
        elapsedMs = elapsedMs,
        budgetMs = resolveCrossingBudgetMs(tier),
        backendName = backendName,
        targetRegionName = targetRegionName,
        contextLabel = contextLabel,
    )

    fun evaluateHandoffDuration(
        elapsedMs: Long,
        budgetMs: Long,
        backendName: String,
        targetRegionName: String,
        contextLabel: String = "",
    ): HandoffEvaluation {
        require(budgetMs > 0L) {
            "Region-crossing handoff budgetMs must be > 0 (was $budgetMs)"
        }
        require(backendName.isNotBlank()) {
            "backendName must not be blank"
        }
        require(targetRegionName.isNotBlank()) {
            "targetRegionName must not be blank"
        }
        val clampedElapsedMs = elapsedMs.coerceAtLeast(0L)
        val withinBudget = clampedElapsedMs <= budgetMs
        val failureMessage = if (withinBudget) {
            null
        } else {
            val contextSuffix = if (contextLabel.isNotBlank()) " ($contextLabel)" else ""
            "[$backendName] Region crossing handoff to $targetRegionName$contextSuffix exceeded " +
                "crossingBudgetMs: elapsed=${clampedElapsedMs}ms, budget=${budgetMs}ms"
        }
        return HandoffEvaluation(
            withinBudget = withinBudget,
            elapsedMs = clampedElapsedMs,
            budgetMs = budgetMs,
            failureMessage = failureMessage,
        )
    }

    fun pssSoakProgressFileName(
        backendName: String,
        useRegionCrossing: Boolean,
    ): String {
        val normalizedBackend = backendName.trim()
        require(normalizedBackend.isNotEmpty()) { "backendName must not be blank" }
        val prefix = if (useRegionCrossing) "region-crossing" else "multi-teleport"
        return "$prefix-soak-progress-$normalizedBackend.txt"
    }

    fun thermalStabilityProgressFileName(
        backendName: String,
        useRegionCrossing: Boolean,
    ): String {
        val normalizedBackend = backendName.trim()
        require(normalizedBackend.isNotEmpty()) { "backendName must not be blank" }
        val prefix = if (useRegionCrossing) {
            "thermal-stability-region-crossing-progress"
        } else {
            "thermal-stability-progress"
        }
        return "$prefix-$normalizedBackend.txt"
    }
}
