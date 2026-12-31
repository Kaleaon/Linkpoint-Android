package app.linkpoint.viewer.ui

import java.io.File
import java.net.JarURLConnection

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

    fun formatFailureReport(): String {
        if (isClean) return ""
        return buildString {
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
                        "remove these from app/src/test/resources/${LayoutInvariantBaseline.RESOURCE_DIR_PATH}/<screen_id>.txt " +
                        "(and delete the shard file if it becomes empty):",
                )
                for (key in staleBaselineKeys) {
                    appendLine("    - $key")
                }
            }
        }
    }
}

/**
 * Loads and evaluates the checked-in shrink-only layout invariant baseline ratchet
 * (`app/src/test/resources/layout/layout_invariant_baseline/<screen_id>.txt`).
 *
 * Each non-comment line has the form:
 * `<screen_id>|<config_name>|<rule_id>|<node_descriptor>`
 */
object LayoutInvariantBaseline {

    const val RESOURCE_DIR_PATH = "layout/layout_invariant_baseline"

    private val VALID_SHARD_FILENAME_REGEX = Regex("^[a-z0-9_]+\\.txt$")

    data class ParsedBaseline(
        val entries: Set<String>,
        val rawOrderedEntries: List<String>,
        val duplicateEntries: List<String>,
        val malformedLines: List<String>,
    )

    data class ParsedShard(
        val fileName: String,
        val screenId: String,
        val entries: Set<String>,
        val rawOrderedEntries: List<String>,
        val duplicateEntries: List<String>,
        val malformedLines: List<String>,
        val mismatchedScreenEntries: List<String>,
        val isEmpty: Boolean,
    )

    data class ParsedShardedBaseline(
        val shards: List<ParsedShard>,
        val entries: Set<String>,
        val duplicateEntries: List<String>,
        val malformedLines: List<String>,
        val unsortedShards: List<String>,
        val mismatchedScreenEntries: List<String>,
        val emptyShardFiles: List<String>,
        val invalidShardFileNames: List<String>,
    )

    fun loadShards(): Map<String, String> {
        val classLoader = javaClass.classLoader
            ?: error("Missing classLoader while loading '$RESOURCE_DIR_PATH'")
        val urls = classLoader.getResources(RESOURCE_DIR_PATH).toList()
        if (urls.isEmpty()) {
            return emptyMap()
        }

        val shards = sortedMapOf<String, String>()
        for (url in urls) {
            when (url.protocol) {
                "file" -> {
                    val dir = File(url.toURI())
                    if (!dir.isDirectory) continue
                    val children = dir.listFiles()?.sortedBy { it.name }.orEmpty()
                    for (child in children) {
                        if (child.isFile) {
                            shards[child.name] = child.readText(Charsets.UTF_8)
                        }
                    }
                }

                "jar" -> {
                    val connection = url.openConnection() as JarURLConnection
                    val prefix = "$RESOURCE_DIR_PATH/"
                    connection.jarFile.use { jar ->
                        val entries = jar.entries().toList()
                            .filter { !it.isDirectory && it.name.startsWith(prefix) }
                            .sortedBy { it.name }
                        for (entry in entries) {
                            val relativeName = entry.name.removePrefix(prefix)
                            if ('/' !in relativeName) {
                                shards[relativeName] = jar.getInputStream(entry)
                                    .bufferedReader(Charsets.UTF_8)
                                    .use { it.readText() }
                            }
                        }
                    }
                }
            }
        }
        return shards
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

    fun parseShards(shards: Map<String, String>): ParsedShardedBaseline {
        val allEntries = linkedSetOf<String>()
        val allDuplicates = mutableListOf<String>()
        val allMalformed = mutableListOf<String>()
        val unsortedShards = mutableListOf<String>()
        val allMismatched = mutableListOf<String>()
        val emptyShards = mutableListOf<String>()
        val invalidFileNames = mutableListOf<String>()
        val parsedShards = mutableListOf<ParsedShard>()

        for (fileName in shards.keys.sorted()) {
            if (!VALID_SHARD_FILENAME_REGEX.matches(fileName)) {
                invalidFileNames += fileName
                continue
            }
            val expectedScreenId = fileName.removeSuffix(".txt")
            val rawText = shards.getValue(fileName)
            val shardSeen = linkedSetOf<String>()
            val shardOrdered = mutableListOf<String>()
            val shardDuplicates = mutableListOf<String>()
            val shardMalformed = mutableListOf<String>()
            val shardMismatched = mutableListOf<String>()

            rawText.lineSequence().forEachIndexed { index, rawLine ->
                val trimmed = rawLine.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEachIndexed
                val parts = trimmed.split('|', limit = 4)
                if (parts.size != 4 || parts.any { it.isBlank() }) {
                    val err = "$fileName:line ${index + 1}: $trimmed"
                    shardMalformed += err
                    allMalformed += err
                    return@forEachIndexed
                }
                val entryScreenId = parts[0]
                if (entryScreenId != expectedScreenId) {
                    val err =
                        "$fileName:line ${index + 1}: entry for screen '$entryScreenId' belongs in '$entryScreenId.txt'"
                    shardMismatched += err
                    allMismatched += err
                }
                shardOrdered += trimmed
                if (!shardSeen.add(trimmed)) {
                    shardDuplicates += "$fileName: $trimmed"
                    allDuplicates += "$fileName: $trimmed"
                } else if (!allEntries.add(trimmed)) {
                    allDuplicates += "$fileName: $trimmed"
                }
            }

            val isEmpty = shardOrdered.isEmpty() && shardMalformed.isEmpty()
            if (isEmpty) {
                emptyShards += fileName
            }
            if (shardOrdered != shardOrdered.sorted()) {
                unsortedShards += fileName
            }

            parsedShards += ParsedShard(
                fileName = fileName,
                screenId = expectedScreenId,
                entries = shardSeen,
                rawOrderedEntries = shardOrdered,
                duplicateEntries = shardDuplicates,
                malformedLines = shardMalformed,
                mismatchedScreenEntries = shardMismatched,
                isEmpty = isEmpty,
            )
        }

        return ParsedShardedBaseline(
            shards = parsedShards,
            entries = allEntries,
            duplicateEntries = allDuplicates,
            malformedLines = allMalformed,
            unsortedShards = unsortedShards,
            mismatchedScreenEntries = allMismatched,
            emptyShardFiles = emptyShards,
            invalidShardFileNames = invalidFileNames,
        )
    }

    fun loadParsedShards(): ParsedShardedBaseline = parseShards(loadShards())

    fun loadEntries(): Set<String> = loadParsedShards().entries

    fun entriesForConfig(baselineEntries: Set<String>, configName: String): Set<String> = baselineEntries.filterTo(linkedSetOf()) { entry ->
        val parts = entry.split('|', limit = 4)
        parts.size == 4 && parts[1] == configName
    }

    fun evaluate(
        configName: String,
        observedViolations: List<LayoutInvariantViolation>,
        baselineEntries: Set<String> = loadEntries(),
        screenIds: Set<String>? = null,
    ): LayoutInvariantBaselineEvaluation {
        val expectedForConfig = entriesForConfig(baselineEntries, configName).filterTo(linkedSetOf()) { entry ->
            if (screenIds == null) {
                true
            } else {
                entry.substringBefore('|') in screenIds
            }
        }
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
