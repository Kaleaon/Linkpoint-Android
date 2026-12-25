package app.linkpoint.buildlogic

import com.sun.management.OperatingSystemMXBean
import org.gradle.api.Action
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.file.Directory
import org.gradle.api.provider.Provider
import org.gradle.api.provider.ProviderFactory
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.Sync
import org.gradle.api.tasks.TaskProvider
import org.gradle.api.tasks.testing.Test
import org.gradle.process.CommandLineArgumentProvider
import java.io.File
import java.lang.management.ManagementFactory

private const val MEMORY_CONSTRAINED_HOST_BYTES = 10L * 1024L * 1024L * 1024L
const val SHARED_ROBOLECTRIC_DEPS_TASK_NAME = "prepareSharedRobolectricDependencies"
const val DEFAULT_ANDROID_UNIT_TEST_FORK_EVERY = 300L
const val DEFAULT_JVM_UNIT_TEST_FORK_EVERY = 150L
const val DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE = "1024m"
const val DEFAULT_JVM_UNIT_TEST_MAX_METASPACE_SIZE = "512m"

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

fun findSharedRobolectricDependenciesTask(project: Project): TaskProvider<Sync>? {
    val rootTasks = project.rootProject.tasks
    return if (SHARED_ROBOLECTRIC_DEPS_TASK_NAME in rootTasks.names) {
        rootTasks.named(SHARED_ROBOLECTRIC_DEPS_TASK_NAME, Sync::class.java)
    } else {
        null
    }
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
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    val dependencyDir: Provider<File>,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf(
        "-Drobolectric.offline=true",
        "-Drobolectric.dependency.dir=${dependencyDir.get().absolutePath}",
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
