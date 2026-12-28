package app.linkpoint.viewer

/**
 * Shared opt-in baseline capture policy for on-device PSS soak and thermal stability
 * instrumentation suites.
 *
 * By default ([ARG_BASELINE_CAPTURE_MODE] unset or `"false"`), all soft threshold, plateau,
 * trim, oscillation, phase-tier, and frame-pacing assertions fail the instrumentation test
 * immediately so PR and release verification gates stay strict.
 *
 * When nightly baseline refresh workflows pass
 * `-Pandroid.testInstrumentationRunnerArguments.linkpoint.baselineCaptureMode=true`, the
 * instrumentation tests still run every phase/teleport, emit complete JSON reports and
 * diagnostics snapshots with accurate `passed` and `violations` fields, and log warnings
 * instead of failing on soft threshold breaches. Fatal crashes, setup errors, and missing
 * telemetry remain hard failures regardless of this flag.
 */
object BaselineCaptureGate {
    const val ARG_BASELINE_CAPTURE_MODE: String = "linkpoint.baselineCaptureMode"

    fun parseBaselineCaptureMode(rawValue: String?): Boolean = rawValue?.trim().equals("true", ignoreCase = true)

    data class Decision(
        val passed: Boolean,
        val violations: List<String>,
        val shouldFailTest: Boolean,
    ) {
        fun enforceOrReport(onCaptureModeWarning: (String) -> Unit) {
            if (passed) return
            val summary = violations.joinToString(separator = "; ")
            if (shouldFailTest) {
                throw AssertionError(summary)
            }
            onCaptureModeWarning(summary)
        }
    }

    fun evaluatePssSoakOutcome(
        backendName: String,
        plateauEvaluation: MemoryPlateauEvaluation,
        trimEvaluations: List<MemoryTrimEvaluation>,
        uiHiddenTierLabel: String? = null,
        baselineCaptureMode: Boolean = false,
    ): Decision {
        val violations = ArrayList<String>()
        if (!plateauEvaluation.passed) {
            val detail = plateauEvaluation.violations.joinToString("; ").ifBlank { "plateauEvaluation.passed=false" }
            violations += "[$backendName] Post-warmup PSS plateau failed: $detail"
        }
        for (trimEval in trimEvaluations) {
            if (!trimEval.passed) {
                val detail = trimEval.violations.joinToString("; ").ifBlank { "passed=false" }
                val tierSuffix = if (trimEval.stageName == "TRIM_MEMORY_UI_HIDDEN" && !uiHiddenTierLabel.isNullOrBlank()) {
                    " (tier=$uiHiddenTierLabel)"
                } else {
                    ""
                }
                violations += "[$backendName] Post-${trimEval.stageName} reclamation failed$tierSuffix: $detail"
            }
        }
        val passed = violations.isEmpty()
        return Decision(
            passed = passed,
            violations = violations,
            shouldFailTest = !passed && !baselineCaptureMode,
        )
    }

    fun evaluateThermalStabilityOutcome(
        backendName: String,
        oscillationCount: Int,
        maxAllowedOscillations: Int,
        observedTierSequence: List<String>,
        phaseTierViolations: List<String>,
        pacingFailures: List<String>,
        rampViolations: List<String>,
        baselineCaptureMode: Boolean = false,
    ): Decision {
        val violations = ArrayList<String>()
        if (oscillationCount > maxAllowedOscillations) {
            violations += "[$backendName] Live tier oscillation count $oscillationCount exceeded max " +
                "$maxAllowedOscillations (tiers=$observedTierSequence)"
        }
        violations.addAll(phaseTierViolations)
        violations.addAll(pacingFailures)
        violations.addAll(rampViolations)
        val passed = violations.isEmpty()
        return Decision(
            passed = passed,
            violations = violations,
            shouldFailTest = !passed && !baselineCaptureMode,
        )
    }
}
