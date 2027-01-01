package app.linkpoint.buildlogic

import com.sun.management.OperatingSystemMXBean
import org.gradle.api.Action
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.artifacts.Configuration
import org.gradle.api.file.Directory
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileCollection
import org.gradle.api.file.FileTreeElement
import org.gradle.api.file.RelativePath
import org.gradle.api.provider.Provider
import org.gradle.api.provider.ProviderFactory
import org.gradle.api.provider.ValueSource
import org.gradle.api.provider.ValueSourceParameters
import org.gradle.api.specs.Spec
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskProvider
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.TestDescriptor
import org.gradle.api.tasks.testing.TestListener
import org.gradle.api.tasks.testing.TestResult
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.gradle.api.tasks.util.PatternSet
import org.gradle.process.CommandLineArgumentProvider
import org.slf4j.LoggerFactory
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.Serializable
import java.lang.management.ManagementFactory
import java.security.MessageDigest
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

private const val MEMORY_CONSTRAINED_HOST_BYTES = 10L * 1024L * 1024L * 1024L
const val SHARED_ROBOLECTRIC_DEPS_TASK_NAME = "prepareSharedRobolectricDependencies"
const val SHARED_ROBOLECTRIC_DEPS_CONFIGURATION_NAME = "sharedRobolectricDependenciesElements"
private const val SHARED_ROBOLECTRIC_DEPS_CONSUMER_CONFIGURATION_NAME = "sharedRobolectricDependencies"
const val DEFAULT_ANDROID_UNIT_TEST_FORK_EVERY = 300L
const val DEFAULT_JVM_UNIT_TEST_FORK_EVERY = 150L
const val DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE = "1024m"
const val DEFAULT_JVM_UNIT_TEST_MAX_METASPACE_SIZE = "512m"
const val TEST_SHARD_INDEX_PROPERTY = "linkpoint.testShardIndex"
const val TEST_SHARD_COUNT_PROPERTY = "linkpoint.testShardCount"
const val TEST_SHARD_TIMING_MANIFEST_PROPERTY = "linkpoint.testShardTimingManifest"
const val TEST_SHARD_MODE_PROPERTY = "linkpoint.testShardMode"
const val ROBORAZZI_ONLY_PROPERTY = "linkpoint.roborazziOnly"
const val EXCLUDE_ROBORAZZI_PROPERTY = "linkpoint.excludeRoborazzi"
const val UNIT_TEST_METHOD_TIMEOUT_SECONDS_PROPERTY = "linkpoint.unitTestMethodTimeoutSeconds"
const val DEFAULT_JVM_UNIT_TEST_METHOD_TIMEOUT_SECONDS = 30L
const val DEFAULT_ANDROID_UNIT_TEST_METHOD_TIMEOUT_SECONDS = 60L
const val PURE_JVM_DEBUG_UNIT_TEST_TASK_NAME = "testDebugJvmUnitTest"
const val DEFAULT_PURE_JVM_UNIT_TEST_MAX_HEAP_SIZE = "512m"

val BENCHMARK_TEST_CLASS_PATTERNS: List<String> =
    listOf(
        "**/*BenchmarkTest.class",
        "**/*BenchmarkTest\$*.class",
    )

fun isPureJvmUnitTestTaskName(taskName: String): Boolean = taskName == PURE_JVM_DEBUG_UNIT_TEST_TASK_NAME ||
    (taskName.startsWith("test") && taskName.endsWith("JvmUnitTest"))

val ROBORAZZI_TEST_CLASS_PATTERNS: List<String> =
    listOf(
        "**/*VisualSnapshotTest.class",
        "**/*VisualSnapshotTest\$*.class",
        "**/CatalogVisualSnapshotCompletenessTest.class",
        "**/CatalogVisualSnapshotCompletenessTest\$*.class",
    )

private const val FNV1A_64_OFFSET_BASIS = -3750763034362895579L // 0xcbf29ce484222325
private const val FNV1A_64_PRIME = 1099511628211L // 0x100000001b3

data class TestShardConfig(
    val index: Int,
    val count: Int,
) {
    init {
        require(count >= 1) { "$TEST_SHARD_COUNT_PROPERTY must be >= 1, got $count." }
        require(index in 0 until count) {
            "$TEST_SHARD_INDEX_PROPERTY must be in 0 until $count, got $index."
        }
    }
}

fun resolveConfiguredTestShard(
    providers: ProviderFactory,
    indexProp: String = TEST_SHARD_INDEX_PROPERTY,
    countProp: String = TEST_SHARD_COUNT_PROPERTY,
): TestShardConfig? {
    val rawIndex = providers.gradleProperty(indexProp).orNull
    val rawCount = providers.gradleProperty(countProp).orNull
    if (rawIndex == null && rawCount == null) {
        return null
    }
    if (rawIndex == null || rawCount == null) {
        throw GradleException(
            "Both $indexProp and $countProp must be set together when sharding tests " +
                "(got $indexProp=${rawIndex?.let { "'$it'" } ?: "unset"}, " +
                "$countProp=${rawCount?.let { "'$it'" } ?: "unset"}).",
        )
    }
    val parsedCount =
        rawCount.trim().toIntOrNull()
            ?: throw GradleException("Invalid integer value '$rawCount' for $countProp.")
    if (parsedCount < 1) {
        throw GradleException("$countProp must be >= 1, got $parsedCount.")
    }
    val parsedIndex =
        rawIndex.trim().toIntOrNull()
            ?: throw GradleException("Invalid integer value '$rawIndex' for $indexProp.")
    if (parsedIndex !in 0 until parsedCount) {
        throw GradleException(
            "$indexProp must be in 0 until $parsedCount, got $parsedIndex.",
        )
    }
    return TestShardConfig(index = parsedIndex, count = parsedCount)
}

private fun resolveConfiguredBooleanProperty(
    providers: ProviderFactory,
    prop: String,
): Boolean {
    val raw = providers.gradleProperty(prop).orNull ?: return false
    return when (raw.trim().lowercase()) {
        "true" -> true
        "false" -> false
        else -> throw GradleException("Invalid boolean value '$raw' for $prop (expected 'true' or 'false').")
    }
}

fun resolveConfiguredRoborazziOnly(
    providers: ProviderFactory,
    prop: String = ROBORAZZI_ONLY_PROPERTY,
): Boolean = resolveConfiguredBooleanProperty(providers, prop)

fun resolveConfiguredExcludeRoborazzi(
    providers: ProviderFactory,
    prop: String = EXCLUDE_ROBORAZZI_PROPERTY,
): Boolean = resolveConfiguredBooleanProperty(providers, prop)

fun canonicalTestShardKey(relativeClassPath: String): String {
    val normalized = relativeClassPath.replace('\\', '/').trimStart('/')
    val withoutExtension = normalized.removeSuffix(".class")
    return withoutExtension.substringBefore('$')
}

fun normalizeTimingManifestKey(rawKey: String): String {
    val trimmed = rawKey.trim().replace('\\', '/').trimStart('/')
    val withoutExtension = trimmed.removeSuffix(".class").removeSuffix(".kt")
    val outerOnly = withoutExtension.substringBefore('$')
    return if ('/' in outerOnly) outerOnly else outerOnly.replace('.', '/')
}

private val ROBORAZZI_TEST_CLASS_SPEC: Spec<FileTreeElement> =
    PatternSet().include(ROBORAZZI_TEST_CLASS_PATTERNS).asSpec

private class RelativeClassPathFileTreeElement(
    relativeClassPath: String,
) : FileTreeElement {
    private val parsedPath = RelativePath.parse(true, relativeClassPath)

    override fun getFile(): File = File(relativeClassPathPath())

    private fun relativeClassPathPath(): String = parsedPath.pathString

    override fun isDirectory(): Boolean = false

    override fun getLastModified(): Long = 0L

    override fun getSize(): Long = 0L

    override fun open() = throw UnsupportedOperationException()

    override fun copyTo(output: java.io.OutputStream) = throw UnsupportedOperationException()

    override fun copyTo(target: File): Boolean = throw UnsupportedOperationException()

    override fun getName(): String = parsedPath.lastName

    override fun getPath(): String = parsedPath.pathString

    override fun getRelativePath(): RelativePath = parsedPath

    override fun getPermissions() = throw UnsupportedOperationException()
}

/**
 * Returns true if [rawKey] (normalized to a canonical `<pkg>/<OuterClass>` key) matches
 * [ROBORAZZI_TEST_CLASS_PATTERNS].
 */
fun isRoborazziTestClassKey(rawKey: String): Boolean {
    val canonicalKey = normalizeTimingManifestKey(rawKey)
    if (canonicalKey.isEmpty()) return false
    return ROBORAZZI_TEST_CLASS_SPEC.isSatisfiedBy(
        RelativeClassPathFileTreeElement("$canonicalKey.class"),
    )
}

/**
 * Filters a timing manifest map against [ROBORAZZI_TEST_CLASS_PATTERNS] before weighted LPT
 * bin packing so excluded test classes do not distort shard weight allocation.
 */
fun filterTestShardTimingsForRoborazzi(
    classTimingsSeconds: Map<String, Double>,
    roborazziOnly: Boolean = false,
    excludeRoborazzi: Boolean = false,
): Map<String, Double> {
    if (roborazziOnly && excludeRoborazzi) {
        throw GradleException(
            "$ROBORAZZI_ONLY_PROPERTY and $EXCLUDE_ROBORAZZI_PROPERTY cannot both be true.",
        )
    }
    if (!roborazziOnly && !excludeRoborazzi) {
        return classTimingsSeconds
    }
    val filtered = LinkedHashMap<String, Double>(classTimingsSeconds.size)
    for ((rawKey, duration) in classTimingsSeconds) {
        val matchesRoborazzi = isRoborazziTestClassKey(rawKey)
        val keep = if (roborazziOnly) matchesRoborazzi else !matchesRoborazzi
        if (keep) {
            val _ = filtered.put(rawKey, duration)
        }
    }
    return filtered
}

private fun parseJsonStringLiteral(
    text: String,
    startIndex: Int,
): Pair<String, Int>? {
    if (startIndex >= text.length || text[startIndex] != '"') return null
    val sb = StringBuilder()
    var i = startIndex + 1
    while (i < text.length) {
        val ch = text[i]
        when {
            ch == '"' -> return sb.toString() to (i + 1)

            ch == '\\' -> {
                if (i + 1 >= text.length) return null
                when (val esc = text[i + 1]) {
                    '"', '\\', '/' -> {
                        val _ = sb.append(esc)
                        i += 2
                    }

                    'b' -> {
                        val _ = sb.append('\b')
                        i += 2
                    }

                    'f' -> {
                        val _ = sb.append('\u000C')
                        i += 2
                    }

                    'n' -> {
                        val _ = sb.append('\n')
                        i += 2
                    }

                    'r' -> {
                        val _ = sb.append('\r')
                        i += 2
                    }

                    't' -> {
                        val _ = sb.append('\t')
                        i += 2
                    }

                    'u' -> {
                        if (i + 6 > text.length) return null
                        val codePoint = text.substring(i + 2, i + 6).toIntOrNull(16) ?: return null
                        val _ = sb.append(codePoint.toChar())
                        i += 6
                    }

                    else -> return null
                }
            }

            else -> {
                val _ = sb.append(ch)
                i += 1
            }
        }
    }
    return null
}

private fun skipJsonWhitespace(
    text: String,
    startIndex: Int,
): Int {
    var i = startIndex
    while (i < text.length && text[i].isWhitespace()) {
        i++
    }
    return i
}

/**
 * Parses a JSON timing manifest containing a `"classTimingsSeconds": { "<canonicalKey>": <seconds>, ... }`
 * object into a map from canonical shard keys to non-negative finite durations in seconds.
 * Duplicate keys (e.g. from nested classes normalizing to the same outer class) are summed.
 */
fun parseTestShardTimingManifest(jsonText: String): Map<String, Double> {
    val sectionMarker = "\"classTimingsSeconds\""
    val markerIndex = jsonText.indexOf(sectionMarker)
    if (markerIndex < 0) return emptyMap()
    var i = skipJsonWhitespace(jsonText, markerIndex + sectionMarker.length)
    if (i >= jsonText.length || jsonText[i] != ':') return emptyMap()
    i = skipJsonWhitespace(jsonText, i + 1)
    if (i >= jsonText.length || jsonText[i] != '{') return emptyMap()
    i++

    val result = LinkedHashMap<String, Double>()
    while (i < jsonText.length) {
        i = skipJsonWhitespace(jsonText, i)
        if (i >= jsonText.length) break
        if (jsonText[i] == '}') break
        val parsedKey = parseJsonStringLiteral(jsonText, i) ?: break
        val rawKey = parsedKey.first
        i = skipJsonWhitespace(jsonText, parsedKey.second)
        if (i >= jsonText.length || jsonText[i] != ':') break
        i = skipJsonWhitespace(jsonText, i + 1)
        val numStart = i
        while (i < jsonText.length && jsonText[i] !in charArrayOf(',', '}', ' ', '\t', '\r', '\n')) {
            i++
        }
        val duration = jsonText.substring(numStart, i).toDoubleOrNull()
        val canonicalKey = normalizeTimingManifestKey(rawKey)
        if (canonicalKey.isNotEmpty() && duration != null && duration.isFinite() && duration >= 0.0) {
            val _ = result.merge(canonicalKey, duration, Double::plus)
        }
        i = skipJsonWhitespace(jsonText, i)
        if (i < jsonText.length && jsonText[i] == ',') {
            i++
        }
    }
    return result
}

const val DEFAULT_ROBOLECTRIC_TEST_WEIGHT_SECONDS = 3.0
const val DEFAULT_JVM_TEST_WEIGHT_SECONDS = 0.5
const val DEFAULT_MAX_UNTRACKED_TEST_SHARD_RATIO = 0.05

fun isRobolectricTestClassKey(rawKey: String): Boolean {
    val key = normalizeTimingManifestKey(rawKey)
    if (key.isEmpty()) return false
    val simpleName = key.substringAfterLast('/')
    return simpleName.contains("Robolectric", ignoreCase = true)
}

fun defaultTestShardWeightSeconds(rawKey: String): Double = if (isRobolectricTestClassKey(rawKey)) {
    DEFAULT_ROBOLECTRIC_TEST_WEIGHT_SECONDS
} else {
    DEFAULT_JVM_TEST_WEIGHT_SECONDS
}

fun effectiveTestShardWeightSeconds(
    rawKey: String,
    classTimingsSeconds: Map<String, Double>,
): Double {
    val key = normalizeTimingManifestKey(rawKey)
    val measured = classTimingsSeconds[key]
    if (measured != null && measured.isFinite() && measured >= 0.0) {
        return measured
    }
    return defaultTestShardWeightSeconds(key)
}

data class TestShardTimingManifestValidation(
    val trackedCount: Int,
    val discoveredCount: Int,
    val untrackedKeys: List<String>,
    val roborazziKeysInManifest: List<String>,
) {
    val untrackedRatio: Double
        get() = if (discoveredCount <= 0) 0.0 else untrackedKeys.size.toDouble() / discoveredCount.toDouble()
}

fun validateTestShardTimingManifest(
    classTimingsSeconds: Map<String, Double>,
    discoveredNonRoborazziTestKeys: Collection<String>,
    maxUntrackedRatio: Double = DEFAULT_MAX_UNTRACKED_TEST_SHARD_RATIO,
): TestShardTimingManifestValidation {
    require(maxUntrackedRatio in 0.0..1.0) {
        "maxUntrackedRatio must be in 0.0..1.0, got $maxUntrackedRatio."
    }
    val normalizedTimingKeys =
        classTimingsSeconds.keys
            .map(::normalizeTimingManifestKey)
            .filter { it.isNotEmpty() }
            .toSet()
    val roborazziInManifest =
        normalizedTimingKeys
            .filter(::isRoborazziTestClassKey)
            .sorted()
    val discoveredNormalized =
        discoveredNonRoborazziTestKeys
            .map(::normalizeTimingManifestKey)
            .filter { it.isNotEmpty() && !isRoborazziTestClassKey(it) }
            .distinct()
            .sorted()
    val untracked = discoveredNormalized.filter { it !in normalizedTimingKeys }
    val result =
        TestShardTimingManifestValidation(
            trackedCount = discoveredNormalized.size - untracked.size,
            discoveredCount = discoveredNormalized.size,
            untrackedKeys = untracked,
            roborazziKeysInManifest = roborazziInManifest,
        )
    if (roborazziInManifest.isNotEmpty()) {
        val sample = roborazziInManifest.take(5).joinToString(", ")
        throw IllegalStateException(
            "Non-Roborazzi shard timing manifest contains ${roborazziInManifest.size} excluded " +
                "Roborazzi snapshot class(es) ($sample). Refresh tools/ci/app_test_shard_timings.json " +
                "using .github/workflows/app-test-shard-timings-refresh.yml or " +
                "tools/ci/report_junit.py --write-shard-timings.",
        )
    }
    if (result.untrackedRatio > maxUntrackedRatio) {
        val pct = String.format(java.util.Locale.ROOT, "%.2f", result.untrackedRatio * 100.0)
        val ceilingPct = String.format(java.util.Locale.ROOT, "%.1f", maxUntrackedRatio * 100.0)
        val sample = untracked.take(10).joinToString(", ")
        throw IllegalStateException(
            "Shard timing manifest drift exceeded ceiling: ${untracked.size} of " +
                "${discoveredNormalized.size} non-Roborazzi test classes ($pct%) are untracked " +
                "(ceiling $ceilingPct%). Sample untracked: [$sample]. Refresh " +
                "tools/ci/app_test_shard_timings.json via " +
                ".github/workflows/app-test-shard-timings-refresh.yml or " +
                "python3 tools/ci/report_junit.py --write-shard-timings " +
                "tools/ci/app_test_shard_timings.json --test-src-dir app/src/test/kotlin " +
                "--merge-existing-shard-timings.",
        )
    }
    return result
}

/**
 * Deterministically assigns known test classes to shards using Longest-Processing-Time-First (LPT)
 * bin packing: entries are sorted by duration descending with canonical key ascending as tie-breaker,
 * and each class is assigned to the shard with the smallest accumulated duration (lowest shard index
 * on ties). Any classes provided via [knownTestClassKeys] that are absent from [classTimingsSeconds]
 * receive type-aware fallback weights via [defaultTestShardWeightSeconds].
 */
fun computeWeightedTestShardAssignments(
    classTimingsSeconds: Map<String, Double>,
    shardCount: Int,
    knownTestClassKeys: Collection<String> = emptyList(),
): Map<String, Int> {
    require(shardCount >= 1) { "$TEST_SHARD_COUNT_PROPERTY must be >= 1, got $shardCount." }
    if (classTimingsSeconds.isEmpty() && knownTestClassKeys.isEmpty()) return emptyMap()

    val normalized = LinkedHashMap<String, Double>(classTimingsSeconds.size + knownTestClassKeys.size)
    for ((rawKey, duration) in classTimingsSeconds) {
        if (!duration.isFinite() || duration < 0.0) continue
        val key = normalizeTimingManifestKey(rawKey)
        if (key.isEmpty()) continue
        val _ = normalized.merge(key, duration, Double::plus)
    }
    for (rawKey in knownTestClassKeys) {
        val key = normalizeTimingManifestKey(rawKey)
        if (key.isEmpty() || key in normalized) continue
        val _ = normalized.put(key, defaultTestShardWeightSeconds(key))
    }
    if (normalized.isEmpty()) return emptyMap()

    if (shardCount == 1) {
        val single = LinkedHashMap<String, Int>(normalized.size)
        for (key in normalized.keys.sorted()) {
            val _ = single.put(key, 0)
        }
        return single
    }

    val sortedEntries =
        normalized.entries.sortedWith(
            compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key },
        )
    val shardLoads = DoubleArray(shardCount)
    val assignments = LinkedHashMap<String, Int>(sortedEntries.size)
    for ((key, duration) in sortedEntries) {
        var bestShard = 0
        var bestLoad = shardLoads[0]
        for (s in 1 until shardCount) {
            if (shardLoads[s] < bestLoad) {
                bestLoad = shardLoads[s]
                bestShard = s
            }
        }
        val _ = assignments.put(key, bestShard)
        shardLoads[bestShard] += duration
    }
    return assignments
}

fun testShardForClass(
    relativeClassPath: String,
    shardCount: Int,
    weightedAssignments: Map<String, Int> = emptyMap(),
): Int {
    require(shardCount >= 1) { "$TEST_SHARD_COUNT_PROPERTY must be >= 1, got $shardCount." }
    if (shardCount == 1) {
        return 0
    }
    val key = canonicalTestShardKey(relativeClassPath)
    val weightedShard = weightedAssignments[key]
    if (weightedShard != null && weightedShard in 0 until shardCount) {
        return weightedShard
    }
    var hash = FNV1A_64_OFFSET_BASIS
    for (i in key.indices) {
        hash = hash xor key[i].code.toLong()
        hash *= FNV1A_64_PRIME
    }
    return java.lang.Long.remainderUnsigned(hash, shardCount.toLong()).toInt()
}

class TestShardExcludeSpec(
    private val shardIndex: Int,
    private val shardCount: Int,
    weightedAssignments: Map<String, Int> = emptyMap(),
) : Spec<FileTreeElement>,
    Serializable {
    private val weightedAssignments: LinkedHashMap<String, Int> = LinkedHashMap(weightedAssignments)

    init {
        require(shardCount >= 1) { "$TEST_SHARD_COUNT_PROPERTY must be >= 1, got $shardCount." }
        require(shardIndex in 0 until shardCount) {
            "$TEST_SHARD_INDEX_PROPERTY must be in 0 until $shardCount, got $shardIndex."
        }
    }

    override fun isSatisfiedBy(element: FileTreeElement): Boolean {
        if (element.isDirectory) {
            return false
        }
        val path = element.relativePath.pathString
        if (!path.endsWith(".class")) {
            return false
        }
        return testShardForClass(path, shardCount, weightedAssignments) != shardIndex
    }

    companion object {
        private const val serialVersionUID: Long = 2L
    }
}

const val TEST_SHARD_KNOWN_CLASS_KEYS_SHA256_PROPERTY = "linkpoint.testShardKnownClassKeysSha256"

fun discoverKnownTestClassKeys(testSourceDir: File): List<String> {
    if (!testSourceDir.isDirectory) return emptyList()
    return testSourceDir
        .walkTopDown()
        .filter { file ->
            file.isFile &&
                file.name.endsWith("Test.kt") &&
                !file.name.endsWith("BenchmarkTest.kt")
        }.map { file ->
            val relPath = file.relativeTo(testSourceDir).path.replace(File.separatorChar, '/').removeSuffix(".kt")
            canonicalTestShardKey(relPath)
        }.filter { it.isNotEmpty() }
        .distinct()
        .sorted()
        .toList()
}

abstract class DiscoveredTestClassKeysValueSource : ValueSource<List<String>, DiscoveredTestClassKeysValueSource.Parameters> {
    interface Parameters : ValueSourceParameters {
        val testSourceDir: DirectoryProperty
    }

    override fun obtain(): List<String> {
        val dir = parameters.testSourceDir.orNull?.asFile ?: return emptyList()
        return discoverKnownTestClassKeys(dir)
    }
}

fun filterTestShardKeysForRoborazzi(
    classKeys: Collection<String>,
    roborazziOnly: Boolean = false,
    excludeRoborazzi: Boolean = false,
): List<String> {
    if (roborazziOnly && excludeRoborazzi) {
        throw GradleException(
            "$ROBORAZZI_ONLY_PROPERTY and $EXCLUDE_ROBORAZZI_PROPERTY cannot both be true.",
        )
    }
    return classKeys
        .asSequence()
        .map(::normalizeTimingManifestKey)
        .filter { it.isNotEmpty() }
        .filter { key ->
            when {
                roborazziOnly -> isRoborazziTestClassKey(key)
                excludeRoborazzi -> !isRoborazziTestClassKey(key)
                else -> true
            }
        }.distinct()
        .sorted()
        .toList()
}

private fun sha256HexOfLines(lines: List<String>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    for (line in lines) {
        digest.update(line.toByteArray(Charsets.UTF_8))
        digest.update('\n'.code.toByte())
    }
    return digest.digest().joinToString(separator = "") { b ->
        String.format(java.util.Locale.ROOT, "%02x", b.toInt() and 0xff)
    }
}

fun configureTestSharding(
    test: Test,
    shard: TestShardConfig?,
    timingManifestFile: File? = null,
    timingManifestContent: String? = null,
    knownTestClassKeys: Collection<String> = emptyList(),
    roborazziOnly: Boolean = false,
    excludeRoborazzi: Boolean = false,
) {
    if (roborazziOnly && excludeRoborazzi) {
        throw GradleException(
            "$ROBORAZZI_ONLY_PROPERTY and $EXCLUDE_ROBORAZZI_PROPERTY cannot both be true.",
        )
    }
    val _ = test.inputs.property("linkpoint.testShard", shard?.let { "${it.index}/${it.count}" } ?: "all")
    val _ = test.inputs.property(ROBORAZZI_ONLY_PROPERTY, roborazziOnly)
    val _ = test.inputs.property(EXCLUDE_ROBORAZZI_PROPERTY, excludeRoborazzi)
    if (shard != null) {
        val manifestText =
            timingManifestContent
                ?: timingManifestFile?.takeIf { it.isFile }?.readText(Charsets.UTF_8)
        val parsedTimings = manifestText?.let { parseTestShardTimingManifest(it) }.orEmpty()
        val timings =
            filterTestShardTimingsForRoborazzi(
                classTimingsSeconds = parsedTimings,
                roborazziOnly = roborazziOnly,
                excludeRoborazzi = excludeRoborazzi,
            )
        val filteredKnownKeys =
            filterTestShardKeysForRoborazzi(
                classKeys = knownTestClassKeys,
                roborazziOnly = roborazziOnly,
                excludeRoborazzi = excludeRoborazzi,
            )
        val weightedAssignments =
            if (timings.isNotEmpty() || filteredKnownKeys.isNotEmpty()) {
                computeWeightedTestShardAssignments(
                    classTimingsSeconds = timings,
                    shardCount = shard.count,
                    knownTestClassKeys = filteredKnownKeys,
                )
            } else {
                emptyMap()
            }
        if (timingManifestFile != null && timingManifestFile.isFile) {
            val _ =
                test.inputs
                    .file(timingManifestFile)
                    .withPropertyName(TEST_SHARD_TIMING_MANIFEST_PROPERTY)
                    .withPathSensitivity(PathSensitivity.NONE)
                    .normalizeLineEndings()
        }
        if (filteredKnownKeys.isNotEmpty()) {
            val _ =
                test.inputs.property(
                    TEST_SHARD_KNOWN_CLASS_KEYS_SHA256_PROPERTY,
                    sha256HexOfLines(filteredKnownKeys),
                )
        }
        val _ =
            test.inputs.property(
                TEST_SHARD_MODE_PROPERTY,
                if (weightedAssignments.isNotEmpty()) "weighted-lpt" else "fnv1a-64",
            )
        val _ = test.exclude(TestShardExcludeSpec(shard.index, shard.count, weightedAssignments))
    } else {
        val _ = test.inputs.property(TEST_SHARD_MODE_PROPERTY, "unsharded")
    }
}

fun configureRoborazziOnlyFiltering(
    test: Test,
    roborazziOnly: Boolean,
    excludeRoborazzi: Boolean = false,
) {
    if (roborazziOnly && excludeRoborazzi) {
        throw GradleException(
            "$ROBORAZZI_ONLY_PROPERTY and $EXCLUDE_ROBORAZZI_PROPERTY cannot both be true.",
        )
    }
    test.inputs.property(ROBORAZZI_ONLY_PROPERTY, roborazziOnly)
    test.inputs.property(EXCLUDE_ROBORAZZI_PROPERTY, excludeRoborazzi)
    if (roborazziOnly) {
        test.include(ROBORAZZI_TEST_CLASS_PATTERNS)
    } else if (excludeRoborazzi) {
        test.exclude(ROBORAZZI_TEST_CLASS_PATTERNS)
    }
}

fun resolveConfiguredMaxConcurrentTestModules(
    providers: ProviderFactory,
    defaultMaxConcurrent: Int = 1,
): Int {
    val raw =
        providers.gradleProperty("linkpoint.maxConcurrentTestModules").orNull
            ?: return defaultMaxConcurrent
    val trimmed = raw.trim()
    val parsed =
        trimmed.toIntOrNull()
            ?: throw GradleException(
                "Invalid integer value '$raw' for linkpoint.maxConcurrentTestModules.",
            )
    if (parsed < 1) {
        throw GradleException(
            "linkpoint.maxConcurrentTestModules must be >= 1, got $parsed.",
        )
    }
    return parsed
}

fun resolveConfiguredMaxConcurrentLibraryLintModules(
    providers: ProviderFactory,
    defaultMaxConcurrent: Int = 1,
): Int {
    val raw =
        providers.gradleProperty("linkpoint.maxConcurrentLibraryLintModules").orNull
            ?: return defaultMaxConcurrent
    val trimmed = raw.trim()
    val parsed =
        trimmed.toIntOrNull()
            ?: throw GradleException(
                "Invalid integer value '$raw' for linkpoint.maxConcurrentLibraryLintModules.",
            )
    if (parsed < 1) {
        throw GradleException(
            "linkpoint.maxConcurrentLibraryLintModules must be >= 1, got $parsed.",
        )
    }
    return parsed
}

fun resolveConfiguredMaxConcurrentKotlinCompileModules(
    providers: ProviderFactory,
    defaultMaxConcurrent: Int = 1,
): Int {
    val raw =
        providers.gradleProperty("linkpoint.maxConcurrentKotlinCompileModules").orNull
            ?: return defaultMaxConcurrent
    val trimmed = raw.trim()
    val parsed =
        trimmed.toIntOrNull()
            ?: throw GradleException(
                "Invalid integer value '$raw' for linkpoint.maxConcurrentKotlinCompileModules.",
            )
    if (parsed < 1) {
        throw GradleException(
            "linkpoint.maxConcurrentKotlinCompileModules must be >= 1, got $parsed.",
        )
    }
    return parsed
}

fun createSharedRobolectricDependenciesConfiguration(project: Project): Configuration {
    val existing = project.configurations.findByName(SHARED_ROBOLECTRIC_DEPS_CONSUMER_CONFIGURATION_NAME)
    if (existing != null) {
        return existing
    }
    val configuration =
        project.configurations.create(SHARED_ROBOLECTRIC_DEPS_CONSUMER_CONFIGURATION_NAME) { config ->
            config.isCanBeConsumed = false
            config.isCanBeResolved = true
        }
    val _ =
        project.dependencies.add(
            configuration.name,
            project.dependencies.project(
                mapOf(
                    "path" to ":",
                    "configuration" to SHARED_ROBOLECTRIC_DEPS_CONFIGURATION_NAME,
                ),
            ),
        )
    return configuration
}

fun resolveConfiguredMaxTestForks(
    providers: ProviderFactory,
    moduleProp: String,
    globalProp: String = "linkpoint.maxTestForks",
): Int? {
    val raw =
        providers.gradleProperty(moduleProp).orNull
            ?: providers.gradleProperty(globalProp).orNull
            ?: return null
    val trimmed = raw.trim()
    val parsed =
        trimmed.toIntOrNull()
            ?: throw GradleException(
                "Invalid integer value '$raw' for $moduleProp / $globalProp.",
            )
    if (parsed < 1) {
        throw GradleException(
            "$moduleProp / $globalProp must be >= 1, got $parsed.",
        )
    }
    return parsed
}

fun resolveConfiguredUnitTestTimeoutMinutes(
    providers: ProviderFactory,
    defaultMinutes: Long = 10L,
): Long {
    val raw =
        providers.gradleProperty("linkpoint.unitTestTimeoutMinutes").orNull
            ?: return defaultMinutes
    val trimmed = raw.trim()
    val parsed =
        trimmed.toLongOrNull()
            ?: throw GradleException(
                "Invalid integer value '$raw' for linkpoint.unitTestTimeoutMinutes.",
            )
    if (parsed < 1L) {
        throw GradleException(
            "linkpoint.unitTestTimeoutMinutes must be >= 1, got $parsed.",
        )
    }
    return parsed
}

fun resolveConfiguredUnitTestMethodTimeoutSeconds(
    providers: ProviderFactory,
    defaultSeconds: Long = DEFAULT_JVM_UNIT_TEST_METHOD_TIMEOUT_SECONDS,
): Long {
    val raw =
        providers.gradleProperty(UNIT_TEST_METHOD_TIMEOUT_SECONDS_PROPERTY).orNull
            ?: return defaultSeconds
    val trimmed = raw.trim()
    val parsed =
        trimmed.toLongOrNull()
            ?: throw GradleException(
                "Invalid integer value '$raw' for $UNIT_TEST_METHOD_TIMEOUT_SECONDS_PROPERTY.",
            )
    if (parsed < 1L) {
        throw GradleException(
            "$UNIT_TEST_METHOD_TIMEOUT_SECONDS_PROPERTY must be >= 1, got $parsed.",
        )
    }
    return parsed
}

class UnitTestMethodTimeoutWatchdogListener(
    private val taskPath: String,
    private val thresholdMillis: Long,
) : TestListener,
    Serializable {
    @Transient
    private var activeTests: ConcurrentHashMap<String, Long>? = null

    @Transient
    private var warnedTests: MutableSet<String>? = null

    @Transient
    private var scheduler: ScheduledExecutorService? = null

    private fun ensureInitialized(): ConcurrentHashMap<String, Long> {
        val existing = activeTests
        if (existing != null) return existing
        synchronized(this) {
            var map = activeTests
            if (map == null) {
                map = ConcurrentHashMap()
                activeTests = map
                warnedTests = ConcurrentHashMap.newKeySet()
            }
            if (scheduler == null) {
                val pollIntervalMillis = (thresholdMillis / 4L).coerceIn(1_000L, 5_000L)
                val executor =
                    Executors.newSingleThreadScheduledExecutor { runnable ->
                        Thread(runnable, "linkpoint-test-watchdog-$taskPath").apply {
                            isDaemon = true
                        }
                    }
                val _ =
                    executor.scheduleAtFixedRate(
                        { checkActiveTests(System.nanoTime()) },
                        pollIntervalMillis,
                        pollIntervalMillis,
                        TimeUnit.MILLISECONDS,
                    )
                scheduler = executor
            }
            return map
        }
    }

    private fun descriptorKey(descriptor: TestDescriptor): String {
        val className = descriptor.className ?: descriptor.parent?.name ?: "<unknown-class>"
        return "$className.${descriptor.name}"
    }

    override fun beforeSuite(suite: TestDescriptor) {
        if (suite.parent == null) {
            val _ = ensureInitialized()
        }
    }

    override fun afterSuite(
        suite: TestDescriptor,
        result: TestResult,
    ) {
        if (suite.parent == null) {
            shutdown()
        }
    }

    override fun beforeTest(testDescriptor: TestDescriptor) {
        val map = ensureInitialized()
        val _ = map.put(descriptorKey(testDescriptor), System.nanoTime())
    }

    override fun afterTest(
        testDescriptor: TestDescriptor,
        result: TestResult,
    ) {
        val key = descriptorKey(testDescriptor)
        val startNanos = activeTests?.remove(key)
        val wasWarned = warnedTests?.remove(key) == true
        if (wasWarned && startNanos != null) {
            val elapsedSeconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - startNanos)
            LoggerFactory
                .getLogger(UnitTestMethodTimeoutWatchdogListener::class.java)
                .warn(
                    "[unit-test-watchdog] {}: slow test {} finished with {} after {}s",
                    taskPath,
                    key,
                    result.resultType,
                    elapsedSeconds,
                )
        }
    }

    internal fun checkActiveTests(
        nowNanos: Long,
        sink: ((String) -> Unit)? = null,
    ) {
        val map = activeTests ?: return
        val warned = warnedTests ?: return
        val thresholdNanos = TimeUnit.MILLISECONDS.toNanos(thresholdMillis)
        val thresholdSeconds = TimeUnit.MILLISECONDS.toSeconds(thresholdMillis)
        val logger =
            if (sink == null) {
                LoggerFactory.getLogger(UnitTestMethodTimeoutWatchdogListener::class.java)
            } else {
                null
            }
        for ((testName, startNanos) in map.entries) {
            val elapsedNanos = nowNanos - startNanos
            if (elapsedNanos >= thresholdNanos && warned.add(testName)) {
                val elapsedSeconds = TimeUnit.NANOSECONDS.toSeconds(elapsedNanos)
                val message =
                    "[unit-test-watchdog] $taskPath: test $testName has been running for " +
                        "${elapsedSeconds}s without JUnit interruption (threshold=${thresholdSeconds}s; " +
                        "possible uninterruptible native/I/O hang or missing TestTimeoutRule)"
                if (sink != null) {
                    sink(message)
                } else {
                    logger?.warn(message)
                }
            }
        }
    }

    internal fun shutdown() {
        synchronized(this) {
            val _ = scheduler?.shutdownNow()
            scheduler = null
            activeTests?.clear()
            warnedTests?.clear()
        }
    }

    companion object {
        private const val serialVersionUID: Long = 1L
    }
}

fun configureUnitTestMethodTimeoutWatchdog(
    test: Test,
    thresholdSeconds: Long,
) {
    require(thresholdSeconds >= 1L) {
        "$UNIT_TEST_METHOD_TIMEOUT_SECONDS_PROPERTY must be >= 1, got $thresholdSeconds."
    }
    val _ = test.systemProperty(UNIT_TEST_METHOD_TIMEOUT_SECONDS_PROPERTY, thresholdSeconds.toString())
    test.addTestListener(
        UnitTestMethodTimeoutWatchdogListener(
            taskPath = test.path,
            thresholdMillis = TimeUnit.SECONDS.toMillis(thresholdSeconds),
        ),
    )
}

fun resolveConfiguredTestForkEvery(
    providers: ProviderFactory,
    moduleProp: String,
    defaultForkEvery: Long,
    globalProp: String = "linkpoint.testForkEvery",
): Long {
    val raw =
        providers.gradleProperty(moduleProp).orNull
            ?: providers.gradleProperty(globalProp).orNull
            ?: return defaultForkEvery
    val trimmed = raw.trim()
    val parsed =
        trimmed.toLongOrNull()
            ?: throw GradleException(
                "Invalid integer value '$raw' for $moduleProp / $globalProp.",
            )
    if (parsed < 1L) {
        throw GradleException(
            "$moduleProp / $globalProp must be >= 1, got $parsed.",
        )
    }
    return parsed
}

fun configureTestWorkerIsolation(
    test: Test,
    forkEvery: Long,
    maxMetaspaceSize: String = DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE,
) {
    test.forkEvery = forkEvery
    val filteredArgs =
        test.jvmArgs
            .orEmpty()
            .filterNot { arg ->
                arg.startsWith("-XX:MaxMetaspaceSize=") ||
                    arg == "-XX:+UseG1GC" ||
                    arg.startsWith("-XX:SoftRefLRUPolicyMSPerMB=")
            }
    test.jvmArgs = filteredArgs
    test.jvmArgs(
        "-XX:MaxMetaspaceSize=$maxMetaspaceSize",
        "-XX:+UseG1GC",
        "-XX:SoftRefLRUPolicyMSPerMB=50",
    )
}

fun configureAdaptiveMaxParallelForks(
    test: Test,
    configuredMaxParallelForks: Int?,
    defaultCap: Int,
) {
    if (configuredMaxParallelForks != null) {
        test.maxParallelForks = configuredMaxParallelForks
    } else {
        test.doFirst(
            Action<Task> { task ->
                val containerTotalMemoryBytes =
                    (ManagementFactory.getOperatingSystemMXBean() as? OperatingSystemMXBean)
                        ?.totalMemorySize
                        ?: 0L
                val isMemoryConstrainedHost =
                    containerTotalMemoryBytes in 1L..MEMORY_CONSTRAINED_HOST_BYTES
                (task as Test).maxParallelForks =
                    if (isMemoryConstrainedHost) {
                        1
                    } else {
                        (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, defaultCap)
                    }
            },
        )
    }
}

class RobolectricOfflineArgProvider(
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    val dependencyDirs: FileCollection,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf(
        "-Drobolectric.offline=true",
        "-Drobolectric.dependency.dir=${dependencyDirs.singleFile.absolutePath}",
    )
}

class BenchmarkReportDirArgProvider(
    @get:Internal
    val reportDir: Provider<Directory>,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf(
        "-Dlinkpoint.benchmark.reportDir=${reportDir.get().asFile.absolutePath}",
    )
}

class LiveLatencyReportDirArgProvider(
    @get:Internal
    val reportDir: Provider<Directory>,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf(
        "-Dlinkpoint.liveLatency.reportDir=${reportDir.get().asFile.absolutePath}",
    )
}

class GeneratedMaterialsDirArgProvider(
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    val materialsDir: Provider<File>,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf(
        "-Dlinkpoint.generated.materials.dir=${materialsDir.get().absolutePath}",
    )
}

internal fun isRobolectricRunnerDescriptor(descriptor: String): Boolean = descriptor.startsWith("Lorg/robolectric/") ||
    descriptor == "Landroidx/test/ext/junit/runners/AndroidJUnit4;" ||
    descriptor.startsWith("Landroidx/test/runner/") ||
    descriptor.contains("Robolectric")

/**
 * Inspects a compiled JVM `.class` file's `RuntimeVisibleAnnotations` without loading the class
 * into the Gradle daemon JVM, returning `true` when the class is annotated with a Robolectric /
 * AndroidX `@RunWith(...)` runner or `@org.robolectric.annotation.Config`.
 */
fun isRobolectricCompiledClassFile(classFile: File): Boolean {
    if (!classFile.isFile || !classFile.name.endsWith(".class")) {
        return false
    }
    return runCatching {
        DataInputStream(BufferedInputStream(FileInputStream(classFile))).use { input ->
            if (input.readInt() != 0xCAFEBABE.toInt()) {
                return false
            }
            val _ = input.readUnsignedShort() // minor_version
            val _ = input.readUnsignedShort() // major_version
            val constantPoolCount = input.readUnsignedShort()
            val utf8Entries = arrayOfNulls<String>(constantPoolCount)
            var index = 1
            while (index < constantPoolCount) {
                when (val tag = input.readUnsignedByte()) {
                    1 -> utf8Entries[index] = input.readUTF()

                    3, 4 -> skipFully(input, 4)

                    5, 6 -> {
                        skipFully(input, 8)
                        index++ // Long and Double occupy two constant pool slots.
                    }

                    7, 8, 16, 19, 20 -> skipFully(input, 2)

                    9, 10, 11, 12, 17, 18 -> skipFully(input, 4)

                    15 -> skipFully(input, 3)

                    else -> return false
                }
                index++
            }

            skipFully(input, 6) // access_flags, this_class, super_class
            val interfacesCount = input.readUnsignedShort()
            skipFully(input, interfacesCount * 2L)

            val fieldsCount = input.readUnsignedShort()
            repeat(fieldsCount) {
                skipMemberInfo(input)
            }
            val methodsCount = input.readUnsignedShort()
            repeat(methodsCount) {
                skipMemberInfo(input)
            }

            val attributesCount = input.readUnsignedShort()
            repeat(attributesCount) {
                val attrNameIndex = input.readUnsignedShort()
                val attrLength = input.readInt().toLong() and 0xFFFFFFFFL
                val attrName = utf8Entries.getOrNull(attrNameIndex)
                if (attrName == "RuntimeVisibleAnnotations") {
                    if (scanRuntimeVisibleAnnotationsForRobolectric(input, utf8Entries)) {
                        return true
                    }
                } else {
                    skipFully(input, attrLength)
                }
            }
            false
        }
    }.getOrDefault(false)
}

private fun skipFully(
    input: DataInputStream,
    bytes: Long,
) {
    var remaining = bytes
    while (remaining > 0L) {
        val skipped = input.skip(remaining)
        if (skipped > 0L) {
            remaining -= skipped
        } else {
            val _ = input.readByte()
            remaining--
        }
    }
}

private fun skipMemberInfo(input: DataInputStream) {
    skipFully(input, 6) // access_flags, name_index, descriptor_index
    val attrsCount = input.readUnsignedShort()
    repeat(attrsCount) {
        val _ = input.readUnsignedShort() // attribute_name_index
        val attrLength = input.readInt().toLong() and 0xFFFFFFFFL
        skipFully(input, attrLength)
    }
}

private fun scanRuntimeVisibleAnnotationsForRobolectric(
    input: DataInputStream,
    utf8Entries: Array<String?>,
): Boolean {
    val numAnnotations = input.readUnsignedShort()
    repeat(numAnnotations) {
        if (scanAnnotationForRobolectric(input, utf8Entries)) {
            return true
        }
    }
    return false
}

private fun scanAnnotationForRobolectric(
    input: DataInputStream,
    utf8Entries: Array<String?>,
): Boolean {
    val typeIndex = input.readUnsignedShort()
    val typeDesc = utf8Entries.getOrNull(typeIndex)
    val numElementValuePairs = input.readUnsignedShort()
    if (typeDesc == "Lorg/robolectric/annotation/Config;") {
        return true
    }
    val isRunWith = typeDesc == "Lorg/junit/runner/RunWith;"
    repeat(numElementValuePairs) {
        val elementNameIndex = input.readUnsignedShort()
        val elementName = utf8Entries.getOrNull(elementNameIndex)
        if (isRunWith && elementName == "value") {
            val tag = input.readUnsignedByte().toChar()
            if (tag == 'c') {
                val classInfoIndex = input.readUnsignedShort()
                val runnerDesc = utf8Entries.getOrNull(classInfoIndex)
                if (runnerDesc != null && isRobolectricRunnerDescriptor(runnerDesc)) {
                    return true
                }
            } else {
                skipElementValueBody(tag, input)
            }
        } else {
            skipElementValue(input)
        }
    }
    return false
}

private fun skipElementValue(input: DataInputStream) {
    val tag = input.readUnsignedByte().toChar()
    skipElementValueBody(tag, input)
}

private fun skipElementValueBody(
    tag: Char,
    input: DataInputStream,
) {
    when (tag) {
        'B', 'C', 'D', 'F', 'I', 'J', 'S', 'Z', 's', 'c' -> skipFully(input, 2)

        'e' -> skipFully(input, 4)

        '@' -> {
            val _ = input.readUnsignedShort() // type_index
            val pairCount = input.readUnsignedShort()
            repeat(pairCount) {
                val _ = input.readUnsignedShort() // element_name_index
                skipElementValue(input)
            }
        }

        '[' -> {
            val numValues = input.readUnsignedShort()
            repeat(numValues) {
                skipElementValue(input)
            }
        }

        else -> throw IllegalStateException("Unsupported JVM annotation element_value tag '$tag'")
    }
}

/**
 * Classifies a compiled `.class` file (and its top-level outer class when nested) as Robolectric
 * or pure-JVM using deterministic bytecode annotation inspection.
 */
fun isRobolectricTestClassFile(classFile: File): Boolean {
    if (!classFile.isFile || !classFile.name.endsWith(".class")) {
        return false
    }
    if (isRobolectricCompiledClassFile(classFile)) {
        return true
    }
    val fileName = classFile.name
    val dollarIndex = fileName.indexOf('$')
    if (dollarIndex > 0) {
        val outerFile = File(classFile.parentFile, "${fileName.substring(0, dollarIndex)}.class")
        if (outerFile.isFile && isRobolectricCompiledClassFile(outerFile)) {
            return true
        }
    }
    return false
}

/**
 * Deterministic, mutually exclusive [Spec] partitioning compiled unit test `.class` files between
 * Robolectric (`includeRobolectric = true`) and pure-JVM (`includeRobolectric = false`) Gradle
 * [Test] tasks.
 *
 * Passed to `Test.exclude(...)`: returns `true` for classes that must be **excluded** from the
 * task. Because both modes evaluate the exact same [isRobolectricTestClassFile] predicate with
 * opposite polarity, every compiled `.class` file is assigned to exactly one task.
 */
class RobolectricTestClassPartitionSpec(
    private val includeRobolectric: Boolean,
) : Spec<FileTreeElement>,
    Serializable {
    override fun isSatisfiedBy(element: FileTreeElement): Boolean {
        if (element.isDirectory) {
            return false
        }
        val path = element.relativePath.pathString
        if (!path.endsWith(".class")) {
            return false
        }
        val isRobolectric = isRobolectricTestClassFile(element.file)
        return if (includeRobolectric) !isRobolectric else isRobolectric
    }

    companion object {
        private const val serialVersionUID: Long = 1L
    }
}

data class UnitTestPartitionReport(
    val pureJvmClasses: List<String>,
    val robolectricClasses: List<String>,
    val skippedClasses: List<String>,
    val duplicateClasses: List<String>,
) {
    val totalClasses: Int
        get() = pureJvmClasses.size + robolectricClasses.size + skippedClasses.size
}

private class FileBackedClassTreeElement(
    private val classFile: File,
    relativeClassPath: String,
) : FileTreeElement {
    private val parsedPath = RelativePath.parse(true, relativeClassPath)

    override fun getFile(): File = classFile

    override fun isDirectory(): Boolean = false

    override fun getLastModified(): Long = classFile.lastModified()

    override fun getSize(): Long = classFile.length()

    override fun open() = FileInputStream(classFile)

    override fun copyTo(output: java.io.OutputStream) = throw UnsupportedOperationException()

    override fun copyTo(target: File): Boolean = throw UnsupportedOperationException()

    override fun getName(): String = parsedPath.lastName

    override fun getPath(): String = parsedPath.pathString

    override fun getRelativePath(): RelativePath = parsedPath

    override fun getPermissions() = throw UnsupportedOperationException()
}

/**
 * Verifies that every compiled unit-test `.class` file across [classRoots] (excluding
 * [excludePatterns]) matches either the pure-JVM partition or the Robolectric partition with zero
 * skipped classes and zero duplicates.
 */
fun verifyUnitTestPartition(
    classRoots: Iterable<File>,
    excludePatterns: Collection<String> = BENCHMARK_TEST_CLASS_PATTERNS,
): UnitTestPartitionReport {
    val excludeSpec =
        if (excludePatterns.isEmpty()) {
            null
        } else {
            PatternSet().include(excludePatterns).asSpec
        }
    val pureJvmExcludeSpec = RobolectricTestClassPartitionSpec(includeRobolectric = false)
    val robolectricExcludeSpec = RobolectricTestClassPartitionSpec(includeRobolectric = true)

    val pureJvm = mutableListOf<String>()
    val robolectric = mutableListOf<String>()
    val skipped = mutableListOf<String>()
    val duplicates = mutableListOf<String>()

    for (root in classRoots) {
        if (!root.isDirectory) continue
        root
            .walkTopDown()
            .filter { it.isFile && it.name.endsWith(".class") }
            .sortedBy { it.path }
            .forEach { classFile ->
                val relPath = classFile.relativeTo(root).path.replace(File.separatorChar, '/')
                val element = FileBackedClassTreeElement(classFile, relPath)
                if (excludeSpec != null && excludeSpec.isSatisfiedBy(element)) {
                    return@forEach
                }
                val inPureJvm = !pureJvmExcludeSpec.isSatisfiedBy(element)
                val inRobolectric = !robolectricExcludeSpec.isSatisfiedBy(element)
                when {
                    inPureJvm && inRobolectric -> duplicates += relPath
                    !inPureJvm && !inRobolectric -> skipped += relPath
                    inPureJvm -> pureJvm += relPath
                    else -> robolectric += relPath
                }
            }
    }

    if (skipped.isNotEmpty() || duplicates.isNotEmpty()) {
        throw GradleException(
            "Unit test partition integrity check failed: " +
                "${skipped.size} skipped class(es) (${skipped.take(5)}), " +
                "${duplicates.size} duplicate class(es) (${duplicates.take(5)}).",
        )
    }

    return UnitTestPartitionReport(
        pureJvmClasses = pureJvm,
        robolectricClasses = robolectric,
        skippedClasses = skipped,
        duplicateClasses = duplicates,
    )
}

fun attachUnitTestPartitionSafeguard(
    test: Test,
    excludePatterns: Collection<String> = BENCHMARK_TEST_CLASS_PATTERNS,
) {
    val patternsCopy = excludePatterns.toList()
    test.doFirst(
        Action<Task> { task ->
            val testTask = task as Test
            val _ =
                verifyUnitTestPartition(
                    classRoots = testTask.testClassesDirs.files,
                    excludePatterns = patternsCopy,
                )
        },
    )
}

/**
 * Registers the lightweight pure-JVM unit-test [Test] task (`testDebugJvmUnitTest`) alongside AGP's
 * Robolectric-configured `testDebugUnitTest` task.
 *
 * The registered task reuses `testDebugUnitTest`'s compiled `testClassesDirs` and `classpath`,
 * runs only non-Robolectric test classes with a `512m` default heap, `512m` Metaspace cap,
 * adaptive parallel forks, and zero `RobolectricOfflineArgProvider` / `appRobolectricTestLimiter`
 * overhead.
 */
fun registerPureJvmUnitTestTask(
    project: Project,
    taskName: String = PURE_JVM_DEBUG_UNIT_TEST_TASK_NAME,
    enabled: Boolean,
    maxHeapSize: String = DEFAULT_PURE_JVM_UNIT_TEST_MAX_HEAP_SIZE,
    configuredMaxParallelForks: Int?,
    defaultMaxForksCap: Int = 2,
    forkEvery: Long = DEFAULT_JVM_UNIT_TEST_FORK_EVERY,
    timeoutMinutes: Long = 10L,
    methodTimeoutSeconds: Long = DEFAULT_JVM_UNIT_TEST_METHOD_TIMEOUT_SECONDS,
    extraConfigure: (Test) -> Unit = {},
): TaskProvider<Test> = project.tasks.register(taskName, Test::class.java) { test ->
    test.group = "verification"
    test.description =
        "Runs pure-JVM debug unit tests (non-Robolectric) with lightweight worker settings."
    test.enabled = enabled
    test.useJUnit()
    test.binaryResultsDirectory.convention(
        project.layout.buildDirectory.dir("test-results/$taskName/binary"),
    )
    test.reports.junitXml.outputLocation.convention(
        project.layout.buildDirectory.dir("test-results/$taskName"),
    )
    test.reports.html.outputLocation.convention(
        project.layout.buildDirectory.dir("reports/tests/$taskName"),
    )
    val _ = test.exclude(BENCHMARK_TEST_CLASS_PATTERNS)
    val _ = test.exclude(RobolectricTestClassPartitionSpec(includeRobolectric = false))
    test.inputs.property("linkpoint.unitTestPartition", "pure-jvm")
    test.maxHeapSize = maxHeapSize
    test.timeout.set(Duration.ofMinutes(timeoutMinutes))
    configureUnitTestMethodTimeoutWatchdog(
        test = test,
        thresholdSeconds = methodTimeoutSeconds,
    )
    configureAdaptiveMaxParallelForks(
        test = test,
        configuredMaxParallelForks = configuredMaxParallelForks,
        defaultCap = defaultMaxForksCap,
    )
    configureTestWorkerIsolation(
        test = test,
        forkEvery = forkEvery,
        maxMetaspaceSize = DEFAULT_JVM_UNIT_TEST_MAX_METASPACE_SIZE,
    )
    attachUnitTestPartitionSafeguard(test)
    val debugUnitTests =
        project.tasks
            .withType(Test::class.java)
            .matching { it.name == "testDebugUnitTest" }
    test.testClassesDirs =
        project.files(project.providers.provider { debugUnitTests.map { it.testClassesDirs } })
    test.classpath =
        project.files(project.providers.provider { debugUnitTests.map { it.classpath } })
    test.testLogging { logging ->
        logging.events(TestLogEvent.FAILED, TestLogEvent.SKIPPED)
        logging.exceptionFormat = TestExceptionFormat.FULL
        logging.showExceptions = true
        logging.showCauses = true
        logging.showStackTraces = true
    }
    extraConfigure(test)
}
