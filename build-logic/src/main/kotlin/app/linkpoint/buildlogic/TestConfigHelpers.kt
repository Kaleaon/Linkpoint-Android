package app.linkpoint.buildlogic

import com.sun.management.OperatingSystemMXBean
import org.gradle.api.Action
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.artifacts.Configuration
import org.gradle.api.file.Directory
import org.gradle.api.file.FileCollection
import org.gradle.api.file.FileTreeElement
import org.gradle.api.provider.Provider
import org.gradle.api.provider.ProviderFactory
import org.gradle.api.specs.Spec
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.testing.Test
import org.gradle.process.CommandLineArgumentProvider
import java.io.File
import java.io.Serializable
import java.lang.management.ManagementFactory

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

/**
 * Deterministically assigns known test classes to shards using Longest-Processing-Time-First (LPT)
 * bin packing: entries are sorted by duration descending with canonical key ascending as tie-breaker,
 * and each class is assigned to the shard with the smallest accumulated duration (lowest shard index
 * on ties).
 */
fun computeWeightedTestShardAssignments(
    classTimingsSeconds: Map<String, Double>,
    shardCount: Int,
): Map<String, Int> {
    require(shardCount >= 1) { "$TEST_SHARD_COUNT_PROPERTY must be >= 1, got $shardCount." }
    if (classTimingsSeconds.isEmpty()) return emptyMap()

    val normalized = LinkedHashMap<String, Double>(classTimingsSeconds.size)
    for ((rawKey, duration) in classTimingsSeconds) {
        if (!duration.isFinite() || duration < 0.0) continue
        val key = normalizeTimingManifestKey(rawKey)
        if (key.isEmpty()) continue
        val _ = normalized.merge(key, duration, Double::plus)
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

fun configureTestSharding(
    test: Test,
    shard: TestShardConfig?,
    timingManifestFile: File? = null,
    timingManifestContent: String? = null,
) {
    val _ = test.inputs.property("linkpoint.testShard", shard?.let { "${it.index}/${it.count}" } ?: "all")
    if (shard != null) {
        val manifestText =
            timingManifestContent
                ?: timingManifestFile?.takeIf { it.isFile }?.readText(Charsets.UTF_8)
        val timings = manifestText?.let { parseTestShardTimingManifest(it) }.orEmpty()
        val weightedAssignments =
            if (timings.isNotEmpty()) {
                computeWeightedTestShardAssignments(timings, shard.count)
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
