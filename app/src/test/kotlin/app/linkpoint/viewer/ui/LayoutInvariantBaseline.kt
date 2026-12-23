package app.linkpoint.viewer.ui

/**
 * Result of comparing observed [LayoutInvariantViolation]s for a matrix configuration against
 * the checked-in shrink-only baseline ratchet.
 */
data class LayoutInvariantBaselineEvaluation(
    val configName: String,
    val newViolations: List<LayoutInvariantViolation>,
    val staleBaselineKeys: List<String>,
    val matchedCount: Int,
) {
    val isClean: Boolean
        get() = newViolations.isEmpty() && staleBaselineKeys.isEmpty()

    fun formatFailureReport(): String = buildString {
        appendLine("Layout invariant baseline ratchet failed for config '$configName':")
        if (newViolations.isNotEmpty()) {
            appendLine("  New unbaselined violations (${newViolations.size}):")
            for (violation in newViolations) {
                appendLine("    - ${violation.formatMessage()}")
                appendLine("      baselineKey: ${violation.baselineKey}")
            }
        }
        if (staleBaselineKeys.isNotEmpty()) {
            appendLine(
                "  Stale baseline entries that no longer reproduce (${staleBaselineKeys.size}) — " +
                    "remove these from app/src/test/resources/${LayoutInvariantBaseline.RESOURCE_PATH}:",
            )
            for (key in staleBaselineKeys) {
                appendLine("    - $key")
            }
        }
    }
}

/**
 * Loads and evaluates the checked-in shrink-only layout invariant baseline ratchet
 * (`app/src/test/resources/layout/layout_invariant_baseline.txt`).
 *
 * Each non-comment line has the form:
 * `<screen_id>|<config_name>|<rule_id>|<node_descriptor>`
 */
object LayoutInvariantBaseline {

    const val RESOURCE_PATH = "layout/layout_invariant_baseline.txt"

    data class ParsedBaseline(
        val entries: Set<String>,
        val rawOrderedEntries: List<String>,
        val duplicateEntries: List<String>,
        val malformedLines: List<String>,
    )

    fun loadRawText(): String {
        val stream = javaClass.classLoader?.getResourceAsStream(RESOURCE_PATH)
            ?: error("Missing layout invariant baseline resource '$RESOURCE_PATH' on test classpath")
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    fun parse(rawText: String): ParsedBaseline {
        val seen = linkedSetOf<String>()
        val ordered = mutableListOf<String>()
        val duplicates = mutableListOf<String>()
        val malformed = mutableListOf<String>()

        rawText.lineSequence().forEachIndexed { index, rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEachIndexed
            val parts = trimmed.split('|', limit = 4)
            if (parts.size != 4 || parts.any { it.isBlank() }) {
                malformed += "line ${index + 1}: $trimmed"
                return@forEachIndexed
            }
            ordered += trimmed
            if (!seen.add(trimmed)) {
                duplicates += trimmed
            }
        }

        return ParsedBaseline(
            entries = seen,
            rawOrderedEntries = ordered,
            duplicateEntries = duplicates,
            malformedLines = malformed,
        )
    }

    fun loadEntries(): Set<String> = parse(loadRawText()).entries

    fun entriesForConfig(baselineEntries: Set<String>, configName: String): Set<String> = baselineEntries.filterTo(linkedSetOf()) { entry ->
        val parts = entry.split('|', limit = 4)
        parts.size == 4 && parts[1] == configName
    }

    fun evaluate(
        configName: String,
        observedViolations: List<LayoutInvariantViolation>,
        baselineEntries: Set<String> = loadEntries(),
    ): LayoutInvariantBaselineEvaluation {
        val expectedForConfig = entriesForConfig(baselineEntries, configName)
        val observedKeys = observedViolations.mapTo(linkedSetOf()) { it.baselineKey }

        val newViolations = observedViolations
            .filter { it.baselineKey !in expectedForConfig }
            .distinctBy { it.baselineKey }
        val staleKeys = expectedForConfig
            .filter { it !in observedKeys }
            .sorted()
        val matchedCount = expectedForConfig.count { it in observedKeys }

        return LayoutInvariantBaselineEvaluation(
            configName = configName,
            newViolations = newViolations,
            staleBaselineKeys = staleKeys,
            matchedCount = matchedCount,
        )
    }
}
