import com.sun.management.OperatingSystemMXBean
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.gradle.process.CommandLineArgumentProvider
import java.io.File
import java.lang.management.ManagementFactory
import java.time.Duration

plugins {
    alias(libs.plugins.android.library)
    // AGP 9 has built-in Kotlin support; do NOT apply org.jetbrains.kotlin.android.
    // Intentionally omits alias(libs.plugins.kotlin.compose) so 3D rendering code
    // compiles without Compose IR overhead.
    alias(libs.plugins.kotlin.serialization)
}

val hasLocalTestSuites =
    rootProject.layout.projectDirectory.dir("app/src/test").asFile.isDirectory ||
        layout.projectDirectory.dir("src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("core/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("mockgrid").asFile.isDirectory
val isImportBuild =
    providers.gradleProperty("linkpoint.importBuild").orNull?.toBoolean() == true ||
        !hasLocalTestSuites
val hasCoreTestFixtures =
    !isImportBuild && rootProject.layout.projectDirectory.dir("core/src/testFixtures").asFile.isDirectory
val hasWorldTestSources =
    !isImportBuild && layout.projectDirectory.dir("src/test").asFile.isDirectory
val hasWorldBenchmarkTestSources =
    !isImportBuild && layout.projectDirectory.dir("src/benchmarkTest/kotlin").asFile.isDirectory
val hasWorldTestFixtures =
    !isImportBuild && layout.projectDirectory.dir("src/testFixtures").asFile.isDirectory
val hasAnyWorldUnitTestSources = hasWorldTestSources || hasWorldBenchmarkTestSources

val worldRobolectricSdk =
    if (hasWorldTestSources) {
        configurations.create("worldRobolectricSdk") {
            isCanBeConsumed = false
            isCanBeResolved = true
        }
    } else {
        null
    }

val prepareWorldRobolectricDependencies =
    worldRobolectricSdk?.let { sdkConfig ->
        tasks.register<Sync>("prepareWorldRobolectricDependencies") {
            from(sdkConfig)
            into(layout.buildDirectory.dir("robolectric-deps"))
        }
    }

class WorldRobolectricOfflineArgProvider(
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    val dependencyDir: Provider<File>,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf(
        "-Drobolectric.offline=true",
        "-Drobolectric.dependency.dir=${dependencyDir.get().absolutePath}",
    )
}

class WorldBenchmarkReportDirArgProvider(
    @get:Internal
    val reportDir: Provider<Directory>,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf(
        "-Dlinkpoint.benchmark.reportDir=${reportDir.get().asFile.absolutePath}",
    )
}

android {
    namespace = "app.linkpoint.viewer.world"
    compileSdk = 37

    defaultConfig {
        minSdk = 29
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = false
        buildConfig = false
    }

    testFixtures {
        enable = hasWorldTestFixtures
    }

    sourceSets {
        if (hasWorldBenchmarkTestSources) {
            getByName("test") {
                kotlin.directories.add("src/benchmarkTest/kotlin")
            }
        }
    }

    fun resolveConfiguredMaxTestForks(moduleProp: String): Int? {
        val raw =
            providers.gradleProperty(moduleProp).orNull
                ?: providers.gradleProperty("linkpoint.maxTestForks").orNull
                ?: return null
        val trimmed = raw.trim()
        val parsed =
            trimmed.toIntOrNull()
                ?: throw org.gradle.api.GradleException(
                    "Invalid integer value '$raw' for $moduleProp / linkpoint.maxTestForks.",
                )
        if (parsed < 1) {
            throw org.gradle.api.GradleException(
                "$moduleProp / linkpoint.maxTestForks must be >= 1, got $parsed.",
            )
        }
        return parsed
    }

    fun resolveConfiguredUnitTestTimeoutMinutes(defaultMinutes: Long = 10L): Long {
        val raw =
            providers.gradleProperty("linkpoint.unitTestTimeoutMinutes").orNull
                ?: return defaultMinutes
        val trimmed = raw.trim()
        val parsed =
            trimmed.toLongOrNull()
                ?: throw org.gradle.api.GradleException(
                    "Invalid integer value '$raw' for linkpoint.unitTestTimeoutMinutes.",
                )
        if (parsed < 1L) {
            throw org.gradle.api.GradleException(
                "linkpoint.unitTestTimeoutMinutes must be >= 1, got $parsed.",
            )
        }
        return parsed
    }

    val worldTestDefaultMaxForksCap = 2
    val configuredWorldTestMaxParallelForks =
        resolveConfiguredMaxTestForks("linkpoint.worldTestMaxParallelForks")
    val worldUnitTestTimeoutMinutes = resolveConfiguredUnitTestTimeoutMinutes()
    val worldTestMaxHeapSize =
        providers
            .gradleProperty("linkpoint.worldTestMaxHeapSize")
            .orNull
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: providers
                .gradleProperty("linkpoint.appTestMaxHeapSize")
                .orNull
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            ?: "1536m"

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            test.enabled = hasWorldTestSources
            test.exclude("**/*BenchmarkTest.class")
            test.maxHeapSize = worldTestMaxHeapSize
            test.forkEvery = 300
            test.timeout.set(Duration.ofMinutes(worldUnitTestTimeoutMinutes))
            val defaultCap = worldTestDefaultMaxForksCap
            if (configuredWorldTestMaxParallelForks != null) {
                test.maxParallelForks = configuredWorldTestMaxParallelForks
            } else {
                test.doFirst(
                    org.gradle.api.Action<Task> {
                        val containerTotalMemoryBytes =
                            (ManagementFactory.getOperatingSystemMXBean() as? OperatingSystemMXBean)
                                ?.totalMemorySize
                                ?: 0L
                        val isMemoryConstrainedHost =
                            containerTotalMemoryBytes in 1L..(10L * 1024L * 1024L * 1024L)
                        (this as Test).maxParallelForks =
                            if (isMemoryConstrainedHost) {
                                1
                            } else {
                                (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, defaultCap)
                            }
                    },
                )
            }
            test.jvmArgs(
                "-XX:MaxMetaspaceSize=1024m",
                "-XX:+UseG1GC",
                "-XX:SoftRefLRUPolicyMSPerMB=50",
            )
            prepareWorldRobolectricDependencies?.let { robolectricTask ->
                test.dependsOn(robolectricTask)
                test.jvmArgumentProviders.add(
                    WorldRobolectricOfflineArgProvider(
                        robolectricTask.map { it.destinationDir },
                    ),
                )
            }
            test.testLogging {
                events(TestLogEvent.FAILED, TestLogEvent.SKIPPED)
                exceptionFormat = TestExceptionFormat.FULL
                showExceptions = true
                showCauses = true
                showStackTraces = true
            }
        }
    }

    lint {
        abortOnError = true
        warningsAsErrors = true
        checkReleaseBuilds = true
        ignoreTestSources = true
        informational += "LintBaseline"
        informational += "ObsoleteLintCustomCheck"
        error += "LintBaselineFixed"
    }
}

if (isImportBuild) {
    tasks.matching { it.name.startsWith("lint") }.configureEach {
        enabled = false
    }
}

abstract class WorldLintAnalysisLimiter : BuildService<BuildServiceParameters.None>

val worldLintAnalysisLimiter =
    gradle.sharedServices.registrations.findByName("appLintAnalysisLimiter")?.service
        ?: gradle.sharedServices.registerIfAbsent(
            "appLintAnalysisLimiter",
            WorldLintAnalysisLimiter::class.java,
        ) {
            maxParallelUsages.set(1)
        }

tasks.matching { it.name.startsWith("lintAnalyze") || it.name.startsWith("lintReport") }.configureEach {
    usesService(worldLintAnalysisLimiter)
}

abstract class WorldKotlinCompileLimiter : BuildService<BuildServiceParameters.None>

val worldKotlinCompileLimiter =
    gradle.sharedServices.registrations.findByName("appKotlinCompileLimiter")?.service
        ?: gradle.sharedServices.registerIfAbsent(
            "appKotlinCompileLimiter",
            WorldKotlinCompileLimiter::class.java,
        ) {
            maxParallelUsages.set(1)
        }

tasks.matching { it.name.startsWith("compile") && it.name.endsWith("Kotlin") }.configureEach {
    usesService(worldKotlinCompileLimiter)
}

dependencies {
    api(project(":core"))
    implementation(libs.androidx.core)
    implementation(libs.androidx.tracing)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    api(libs.filament.android)
    api(libs.filamat.android)
    implementation(libs.arcore)
    if (hasWorldTestFixtures) {
        testFixturesImplementation(project(":core"))
        testFixturesImplementation(libs.kotlinx.coroutines.android)
    }
    if (hasAnyWorldUnitTestSources) {
        testImplementation(libs.junit)
        testImplementation(libs.kotlinx.coroutines.test)
        if (hasCoreTestFixtures) {
            testImplementation(testFixtures(project(":core")))
        }
    }
    if (hasWorldTestSources) {
        testImplementation(libs.robolectric)
        testImplementation(libs.androidx.test.core.ktx)
        testImplementation(libs.androidx.test.ext.junit)
        "worldRobolectricSdk"(libs.robolectric.android.all)
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
        freeCompilerArgs.add("-Xreturn-value-checker=check")
    }
}

if (hasWorldBenchmarkTestSources) {
    val rootProjectDir = rootProject.layout.projectDirectory
    val worldBenchmarkReportDir =
        providers
            .gradleProperty("linkpoint.benchmark.reportDir")
            .map { rootProjectDir.dir(it) }
            .orElse(layout.buildDirectory.dir("reports/benchmarks"))
    tasks.register<Test>("benchmarkTest") {
        group = "verification"
        description = "Runs opt-in wall-clock microbenchmark tests for :world in isolation."
        useJUnit()
        include("**/*BenchmarkTest.class")
        maxHeapSize = "2g"
        maxParallelForks = 1
        timeout.set(Duration.ofMinutes(10))
        outputs.upToDateWhen { false }
        jvmArgumentProviders.add(WorldBenchmarkReportDirArgProvider(worldBenchmarkReportDir))
        doFirst {
            val reportDirFile = worldBenchmarkReportDir.get().asFile
            if (reportDirFile.isDirectory) {
                reportDirFile.listFiles { file -> file.isFile && file.name.endsWith(".json") }?.forEach { it.delete() }
            } else {
                reportDirFile.mkdirs()
            }
        }
        val debugUnitTests = tasks.withType<Test>().matching { it.name == "testDebugUnitTest" }
        testClassesDirs = files(providers.provider { debugUnitTests.map { it.testClassesDirs } })
        classpath = files(providers.provider { debugUnitTests.map { it.classpath } })
        prepareWorldRobolectricDependencies?.let { robolectricTask ->
            dependsOn(robolectricTask)
            jvmArgumentProviders.add(
                WorldRobolectricOfflineArgProvider(
                    robolectricTask.map { it.destinationDir },
                ),
            )
        }
        testLogging {
            events(TestLogEvent.FAILED, TestLogEvent.SKIPPED)
            exceptionFormat = TestExceptionFormat.FULL
            showExceptions = true
            showCauses = true
            showStackTraces = true
        }
    }
}
