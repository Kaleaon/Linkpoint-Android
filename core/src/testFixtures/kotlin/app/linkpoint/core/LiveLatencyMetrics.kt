package app.linkpoint.core

import app.linkpoint.core.net.Circuit
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.math.ceil

@Serializable
data class LiveLatencyOperationMetric(
    val name: String,
    val elapsedMs: Long,
    val p95Ms: Long? = null,
    val sampleCount: Int = 1,
    val budgetMs: Long? = null,
    val status: String = "PASS",
)

@Serializable
data class LiveAssetCompletionMetric(
    val kind: String,
    val requested: Int,
    val completed: Int,
    val failed: Int,
    val completionRate: Double,
    val minCompletionRate: Double? = null,
    val status: String = "PASS",
)

@Serializable
data class LiveBudgetViolation(
    val metric: String,
    val measured: String,
    val threshold: String,
    val severity: String,
)

@Serializable
data class LiveLatencyReport(
    val testClass: String,
    val testName: String,
    val elapsedMs: Long,
    val p95Ms: Long? = null,
    val lastPingRttMs: Long = -1L,
    val packetLossRatio: Float = 0f,
    val budgetMode: String = LiveLatencyBudgetMode.WARN.wireName,
    val budgetStatus: String = "PASS",
    val operations: List<LiveLatencyOperationMetric> = emptyList(),
    val assets: List<LiveAssetCompletionMetric> = emptyList(),
    val violations: List<LiveBudgetViolation> = emptyList(),
)

enum class LiveLatencyBudgetMode(val wireName: String) {
    WARN("warn"),
    STRICT("strict"),
    ;

    companion object {
        fun parse(raw: String?): LiveLatencyBudgetMode = when (raw?.trim()?.lowercase()) {
            "strict", "fail", "error", "1", "true" -> STRICT
            else -> WARN
        }
    }
}

data class LiveLatencyBudgets(
    val mode: LiveLatencyBudgetMode = LiveLatencyBudgetMode.WARN,
    val operationBudgetsMs: Map<String, Long> = DEFAULT_OPERATION_BUDGETS_MS,
    val maxPingRttMs: Long = DEFAULT_MAX_PING_RTT_MS,
    val maxPacketLossRatio: Float = DEFAULT_MAX_PACKET_LOSS_RATIO,
    val minAssetCompletionRate: Double = DEFAULT_MIN_ASSET_COMPLETION_RATE,
) {
    fun budgetForOperation(name: String): Long? = operationBudgetsMs[name]

    companion object {
        const val DEFAULT_MAX_PING_RTT_MS: Long = 500L
        const val DEFAULT_MAX_PACKET_LOSS_RATIO: Float = 0.05f
        const val DEFAULT_MIN_ASSET_COMPLETION_RATE: Double = 0.90

        val DEFAULT_OPERATION_BUDGETS_MS: Map<String, Long> = mapOf(
            "login" to 15_000L,
            "region_handshake" to 15_000L,
            "terrain_completion" to 20_000L,
            "capabilities" to 15_000L,
            "object_streaming" to 60_000L,
            "prim_geometry" to 10_000L,
            "asset_fetches" to 60_000L,
            "chat_echo" to 10_000L,
            "inventory_fetch" to 15_000L,
            "local_teleport" to 15_000L,
            "inter_region_teleport" to 30_000L,
            "border_crossing" to 30_000L,
        )

        private val OPERATION_ENV_KEYS: Map<String, String> = mapOf(
            "login" to "OPENSIM_BUDGET_LOGIN_MS",
            "region_handshake" to "OPENSIM_BUDGET_REGION_HANDSHAKE_MS",
            "terrain_completion" to "OPENSIM_BUDGET_TERRAIN_MS",
            "capabilities" to "OPENSIM_BUDGET_CAPABILITIES_MS",
            "object_streaming" to "OPENSIM_BUDGET_OBJECT_STREAMING_MS",
            "prim_geometry" to "OPENSIM_BUDGET_PRIM_GEOMETRY_MS",
            "asset_fetches" to "OPENSIM_BUDGET_ASSET_FETCHES_MS",
            "chat_echo" to "OPENSIM_BUDGET_CHAT_ECHO_MS",
            "inventory_fetch" to "OPENSIM_BUDGET_INVENTORY_FETCH_MS",
            "local_teleport" to "OPENSIM_BUDGET_LOCAL_TELEPORT_MS",
            "inter_region_teleport" to "OPENSIM_BUDGET_INTER_REGION_TELEPORT_MS",
            "border_crossing" to "OPENSIM_BUDGET_BORDER_CROSSING_MS",
        )

        fun fromEnv(env: (String) -> String? = System::getenv): LiveLatencyBudgets {
            val mode = LiveLatencyBudgetMode.parse(env("OPENSIM_LATENCY_BUDGET_MODE"))
            val opBudgets = LinkedHashMap(DEFAULT_OPERATION_BUDGETS_MS)
            for ((opName, envKey) in OPERATION_ENV_KEYS) {
                env(envKey)?.trim()?.toLongOrNull()?.takeIf { it > 0L }?.let { opBudgets[opName] = it }
            }
            val maxPingRttMs = env("OPENSIM_BUDGET_PING_RTT_MS")?.trim()?.toLongOrNull()?.takeIf { it > 0L }
                ?: DEFAULT_MAX_PING_RTT_MS
            val maxPacketLossRatio = env("OPENSIM_BUDGET_PACKET_LOSS_RATIO")?.trim()?.toFloatOrNull()?.takeIf { it in 0f..1f }
                ?: DEFAULT_MAX_PACKET_LOSS_RATIO
            val minAssetCompletionRate = env("OPENSIM_BUDGET_ASSET_COMPLETION_RATE")?.trim()?.toDoubleOrNull()?.takeIf { it in 0.0..1.0 }
                ?: DEFAULT_MIN_ASSET_COMPLETION_RATE
            return LiveLatencyBudgets(
                mode = mode,
                operationBudgetsMs = opBudgets,
                maxPingRttMs = maxPingRttMs,
                maxPacketLossRatio = maxPacketLossRatio,
                minAssetCompletionRate = minAssetCompletionRate,
            )
        }
    }
}

/**
 * Collects operation latency samples, asset completion rates, and [Circuit] RTT / packet-loss
 * metrics during a live OpenSim test, writes one structured JSON report under
 * `core/build/reports/live-latency/`, and enforces configured soft-warning or strict budgets.
 */
class LiveLatencyRecorder(
    private val testClass: String,
    private val testName: String,
    private val budgets: LiveLatencyBudgets = LiveLatencyBudgets.fromEnv(),
    private val reportDir: File = defaultReportDir(),
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private val startedAtMs: Long = clockMs()
    private val operationSamples = LinkedHashMap<String, MutableList<Long>>()
    private val assetMetrics = ArrayList<LiveAssetCompletionMetric>()
    private var lastPingRttMs: Long = -1L
    private var packetLossRatio: Float = 0f

    fun recordOperation(name: String, elapsedMs: Long) {
        val clamped = elapsedMs.coerceAtLeast(0L)
        operationSamples.getOrPut(name) { ArrayList() }.add(clamped)
    }

    inline fun <T> measure(name: String, block: () -> T): T {
        val t0 = System.nanoTime()
        return try {
            block()
        } finally {
            val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
            recordOperation(name, elapsedMs)
        }
    }

    fun recordAssetCompletion(kind: String, requested: Int, completed: Int, failed: Int = (requested - completed).coerceAtLeast(0)) {
        if (requested <= 0) return
        val rate = completed.toDouble() / requested.toDouble()
        val threshold = budgets.minAssetCompletionRate
        val breached = rate < threshold
        val status = if (breached) violationSeverity() else "PASS"
        assetMetrics += LiveAssetCompletionMetric(
            kind = kind,
            requested = requested,
            completed = completed,
            failed = failed,
            completionRate = rate,
            minCompletionRate = threshold,
            status = status,
        )
    }

    fun captureCircuit(circuit: Circuit?) {
        if (circuit == null) return
        captureCircuitMetrics(circuit.lastPingRttMs, circuit.packetLossRatio)
    }

    fun captureCircuitMetrics(pingRttMs: Long, lossRatio: Float) {
        if (pingRttMs >= 0L) {
            lastPingRttMs = if (lastPingRttMs < 0L) pingRttMs else maxOf(lastPingRttMs, pingRttMs)
        }
        val clampedLoss = lossRatio.coerceIn(0f, 1f)
        if (clampedLoss > packetLossRatio) {
            packetLossRatio = clampedLoss
        }
    }

    fun buildReport(): LiveLatencyReport {
        val totalElapsedMs = (clockMs() - startedAtMs).coerceAtLeast(0L)
        val violations = ArrayList<LiveBudgetViolation>()
        val severity = violationSeverity()

        val operations = operationSamples.map { (name, samples) ->
            val maxOrTotal = samples.maxOrNull() ?: 0L
            val p95 = computeP95(samples)
            val budget = budgets.budgetForOperation(name)
            val breached = budget != null && maxOrTotal > budget
            if (breached) {
                violations += LiveBudgetViolation(
                    metric = "operation:$name",
                    measured = "${maxOrTotal}ms",
                    threshold = "${budget}ms",
                    severity = severity,
                )
            }
            LiveLatencyOperationMetric(
                name = name,
                elapsedMs = maxOrTotal,
                p95Ms = p95,
                sampleCount = samples.size,
                budgetMs = budget,
                status = if (breached) severity else "PASS",
            )
        }

        val allSamples = operationSamples.values.flatten()
        val overallP95 = if (allSamples.isNotEmpty()) computeP95(allSamples) else null

        if (lastPingRttMs >= 0L && lastPingRttMs > budgets.maxPingRttMs) {
            violations += LiveBudgetViolation(
                metric = "circuit.lastPingRttMs",
                measured = "${lastPingRttMs}ms",
                threshold = "${budgets.maxPingRttMs}ms",
                severity = severity,
            )
        }

        if (packetLossRatio > budgets.maxPacketLossRatio) {
            violations += LiveBudgetViolation(
                metric = "circuit.packetLossRatio",
                measured = "%.4f".format(java.util.Locale.US, packetLossRatio),
                threshold = "%.4f".format(java.util.Locale.US, budgets.maxPacketLossRatio),
                severity = severity,
            )
        }

        for (asset in assetMetrics) {
            val minRate = asset.minCompletionRate ?: continue
            if (asset.completionRate < minRate) {
                violations += LiveBudgetViolation(
                    metric = "asset.${asset.kind}.completionRate",
                    measured = "%.3f (%d/%d)".format(java.util.Locale.US, asset.completionRate, asset.completed, asset.requested),
                    threshold = "%.3f".format(java.util.Locale.US, minRate),
                    severity = severity,
                )
            }
        }

        val budgetStatus = when {
            violations.isEmpty() -> "PASS"
            budgets.mode == LiveLatencyBudgetMode.STRICT -> "FAIL"
            else -> "WARN"
        }

        return LiveLatencyReport(
            testClass = testClass,
            testName = testName,
            elapsedMs = totalElapsedMs,
            p95Ms = overallP95,
            lastPingRttMs = lastPingRttMs,
            packetLossRatio = packetLossRatio,
            budgetMode = budgets.mode.wireName,
            budgetStatus = budgetStatus,
            operations = operations,
            assets = assetMetrics.toList(),
            violations = violations,
        )
    }

    /**
     * Writes the JSON report to [reportDir] and returns the generated [LiveLatencyReport].
     * When [enforceBudgets] is true and [budgets.mode] is [LiveLatencyBudgetMode.STRICT],
     * throws [AssertionError] with every breached metric's measured value and threshold.
     */
    fun finishAndWrite(enforceBudgets: Boolean = true): LiveLatencyReport {
        val report = buildReport()
        val _ = writeReport(report)
        if (report.violations.isNotEmpty()) {
            val summary = report.violations.joinToString("; ") { v ->
                "${v.metric} measured=${v.measured} threshold=${v.threshold}"
            }
            println("LIVE BUDGET ${report.budgetStatus} [$testClass.$testName]: $summary")
            if (enforceBudgets && budgets.mode == LiveLatencyBudgetMode.STRICT) {
                throw AssertionError(
                    "Live latency/loss budget exceeded in $testClass.$testName: $summary",
                )
            }
        }
        return report
    }

    fun writeReport(report: LiveLatencyReport): File {
        val _ = reportDir.mkdirs()
        val safeName = "${testClass}_$testName".replace(Regex("[^A-Za-z0-9._-]"), "_")
        val outFile = File(reportDir, "$safeName.json")
        outFile.writeText(prettyJson.encodeToString(report) + "\n")
        return outFile
    }

    private fun violationSeverity(): String = if (budgets.mode == LiveLatencyBudgetMode.STRICT) "FAIL" else "WARN"

    companion object {
        private val prettyJson = Json {
            prettyPrint = true
            encodeDefaults = true
        }

        fun computeP95(samples: List<Long>): Long? {
            if (samples.isEmpty()) return null
            val sorted = samples.sorted()
            val index = (ceil(sorted.size * 0.95).toInt() - 1).coerceIn(0, sorted.lastIndex)
            return sorted[index]
        }

        fun defaultReportDir(): File {
            val envDir = System.getenv("OPENSIM_LATENCY_REPORT_DIR")?.trim()?.takeIf { it.isNotEmpty() }
            if (envDir != null) return File(envDir)
            val sysProp = System.getProperty("linkpoint.liveLatency.reportDir")?.trim()?.takeIf { it.isNotEmpty() }
            if (sysProp != null) return File(sysProp)
            val coreSubdir = File("core/build")
            return if (coreSubdir.isDirectory) {
                File(coreSubdir, "reports/live-latency")
            } else {
                File("build/reports/live-latency")
            }
        }
    }
}
