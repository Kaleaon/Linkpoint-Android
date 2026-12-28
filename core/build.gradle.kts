import app.linkpoint.buildlogic.BenchmarkReportDirArgProvider
import app.linkpoint.buildlogic.DEFAULT_JVM_UNIT_TEST_FORK_EVERY
import app.linkpoint.buildlogic.DEFAULT_JVM_UNIT_TEST_MAX_METASPACE_SIZE
import app.linkpoint.buildlogic.DEFAULT_JVM_UNIT_TEST_METHOD_TIMEOUT_SECONDS
import app.linkpoint.buildlogic.LiveLatencyReportDirArgProvider
import app.linkpoint.buildlogic.configureAdaptiveMaxParallelForks
import app.linkpoint.buildlogic.configureTestWorkerIsolation
import app.linkpoint.buildlogic.configureUnitTestMethodTimeoutWatchdog
import app.linkpoint.buildlogic.isImportBuild
import app.linkpoint.buildlogic.resolveConfiguredMaxTestForks
import app.linkpoint.buildlogic.resolveConfiguredTestForkEvery
import app.linkpoint.buildlogic.resolveConfiguredUnitTestMethodTimeoutSeconds
import app.linkpoint.buildlogic.resolveConfiguredUnitTestTimeoutMinutes
import org.gradle.api.artifacts.type.ArtifactTypeDefinition
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.gradle.jvm.tasks.Jar
import org.gradle.language.base.plugins.LifecycleBasePlugin
import java.time.Duration

plugins {
    id("linkpoint.build-logic")
    id("linkpoint.git-hooks")
    id("linkpoint.spotless")
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

val isImportBuild = isImportBuild(project)
val hasTestFixtures =
    !isImportBuild && layout.projectDirectory.dir("src/testFixtures").asFile.isDirectory
val hasUnitTestSources =
    !isImportBuild && layout.projectDirectory.dir("src/test").asFile.isDirectory
val hasLiveTestSources =
    !isImportBuild && layout.projectDirectory.dir("src/liveTest").asFile.isDirectory
val hasBenchmarkTestSources =
    !isImportBuild && layout.projectDirectory.dir("src/benchmarkTest").asFile.isDirectory
val hasSettingsTestSources =
    !isImportBuild && layout.projectDirectory.dir("src/settingsTest").asFile.isDirectory

if (hasTestFixtures) {
    apply(plugin = "java-test-fixtures")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
        freeCompilerArgs.add("-Xreturn-value-checker=check")
    }
}

val mcpSchema = sourceSets.create("mcpSchema")

sourceSets.named("main") {
    compileClasspath += mcpSchema.output
    runtimeClasspath += mcpSchema.output
}

if (hasUnitTestSources) {
    sourceSets.named("test") {
        compileClasspath += mcpSchema.output
        runtimeClasspath += mcpSchema.output
    }
}

if (hasTestFixtures) {
    sourceSets.named("testFixtures") {
        compileClasspath += mcpSchema.output
        runtimeClasspath += mcpSchema.output
    }
    tasks.named<Copy>("processTestFixturesResources") {
        from(isolated.rootProject.projectDirectory.file("tools/ci/canonical_workloads.json")) {
            into("app/linkpoint/core/benchmark")
        }
    }
}

kotlin.target.compilations.getByName("main").associateWith(
    kotlin.target.compilations.getByName("mcpSchema"),
)

if (hasUnitTestSources) {
    kotlin.target.compilations.getByName("test").associateWith(
        kotlin.target.compilations.getByName("mcpSchema"),
    )
}

tasks.named<Jar>("jar") {
    from(mcpSchema.output)
}

configurations.named("apiElements") {
    outgoing.variants.matching { it.name == "classes" }.configureEach {
        // Kotlin-only source set: its java classes dir is never created
        // (compileMcpSchemaJava is NO-SOURCE) and AGP fails walking a
        // missing runtime-classpath directory, so publish only the
        // kotlin classes dir.
        mcpSchema.output.classesDirs
            .filter { it.path.replace('\\', '/').contains("/classes/kotlin/") }
            .forEach { classesDir ->
                artifact(classesDir) {
                    type = ArtifactTypeDefinition.JVM_CLASS_DIRECTORY
                    builtBy(mcpSchema.classesTaskName)
                }
            }
    }
}

// Android consumers dex the runtimeElements classes variant, not the jar:
// without this, mcpSchema classes (McpAccessScope et al.) compile but are
// missing from the APK and crash on first class load.
configurations.named("runtimeElements") {
    outgoing.variants.matching { it.name == "classes" }.configureEach {
        // Kotlin-only source set: its java classes dir is never created
        // (compileMcpSchemaJava is NO-SOURCE) and AGP fails walking a
        // missing runtime-classpath directory, so publish only the
        // kotlin classes dir.
        mcpSchema.output.classesDirs
            .filter { it.path.replace('\\', '/').contains("/classes/kotlin/") }
            .forEach { classesDir ->
                artifact(classesDir) {
                    type = ArtifactTypeDefinition.JVM_CLASS_DIRECTORY
                    builtBy(mcpSchema.classesTaskName)
                }
            }
    }
}

val mcpSchemaJar =
    tasks.register<Jar>("mcpSchemaJar") {
        archiveClassifier.set("mcp-schema")
        from(mcpSchema.output)
    }

configurations.create("mcpSchemaRuntimeElements") {
    isCanBeConsumed = true
    isCanBeResolved = false
    extendsFrom(configurations.getByName(mcpSchema.implementationConfigurationName))
    extendsFrom(configurations.getByName(mcpSchema.runtimeOnlyConfigurationName))
    outgoing.artifact(mcpSchemaJar)
}

val liveTest =
    if (hasLiveTestSources) {
        sourceSets.create("liveTest") {
            compileClasspath += sourceSets.main.get().output + mcpSchema.output
            runtimeClasspath += sourceSets.main.get().output + mcpSchema.output
        }
    } else {
        null
    }

val benchmarkTest =
    if (hasBenchmarkTestSources) {
        sourceSets.create("benchmarkTest") {
            compileClasspath += sourceSets.main.get().output + mcpSchema.output
            runtimeClasspath += sourceSets.main.get().output + mcpSchema.output
        }
    } else {
        null
    }

val settingsTest =
    if (hasSettingsTestSources) {
        sourceSets.create("settingsTest") {
            compileClasspath += sourceSets.main.get().output + mcpSchema.output
            runtimeClasspath += sourceSets.main.get().output + mcpSchema.output
        }
    } else {
        null
    }

if (liveTest != null) {
    configurations.named(liveTest.implementationConfigurationName) {
        extendsFrom(configurations.implementation.get())
    }
    configurations.named(liveTest.runtimeOnlyConfigurationName) {
        extendsFrom(configurations.runtimeOnly.get())
    }
    kotlin.target.compilations.getByName("liveTest").associateWith(
        kotlin.target.compilations.getByName("main"),
    )
}

if (benchmarkTest != null) {
    configurations.named(benchmarkTest.implementationConfigurationName) {
        extendsFrom(configurations.implementation.get())
    }
    configurations.named(benchmarkTest.runtimeOnlyConfigurationName) {
        extendsFrom(configurations.runtimeOnly.get())
    }
    kotlin.target.compilations.getByName("benchmarkTest").associateWith(
        kotlin.target.compilations.getByName("main"),
    )
}

if (settingsTest != null) {
    configurations.named(settingsTest.implementationConfigurationName) {
        extendsFrom(configurations.implementation.get())
    }
    configurations.named(settingsTest.runtimeOnlyConfigurationName) {
        extendsFrom(configurations.runtimeOnly.get())
    }
    kotlin.target.compilations.getByName("settingsTest").associateWith(
        kotlin.target.compilations.getByName("main"),
    )
}

tasks.withType<JavaCompile>().configureEach { options.release.set(17) }

dependencies {
    "mcpSchemaImplementation"(libs.kotlinx.serialization.json)
    api(project(":wear-contract"))
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    if (hasTestFixtures) {
        "testFixturesApi"(libs.junit)
    }
    if (hasUnitTestSources) {
        testImplementation(libs.junit)
        testImplementation(libs.kotlinx.coroutines.test)
    }
    if (liveTest != null) {
        if (hasTestFixtures) {
            "liveTestImplementation"(testFixtures(project(":core")))
        }
        "liveTestImplementation"(libs.junit)
        "liveTestImplementation"(libs.kotlinx.coroutines.test)
    }
    if (benchmarkTest != null) {
        if (hasTestFixtures) {
            "benchmarkTestImplementation"(testFixtures(project(":core")))
        }
        "benchmarkTestImplementation"(libs.junit)
        "benchmarkTestImplementation"(libs.kotlinx.coroutines.test)
    }
    if (settingsTest != null) {
        "settingsTestImplementation"(libs.junit)
    }
}

val coreTestDefaultMaxForksCap = 2
val configuredCoreTestMaxParallelForks =
    resolveConfiguredMaxTestForks(providers, "linkpoint.coreTestMaxParallelForks")
val configuredCoreTestForkEvery =
    resolveConfiguredTestForkEvery(
        providers = providers,
        moduleProp = "linkpoint.coreTestForkEvery",
        defaultForkEvery = DEFAULT_JVM_UNIT_TEST_FORK_EVERY,
    )
val coreUnitTestTimeoutMinutes = resolveConfiguredUnitTestTimeoutMinutes(providers, defaultMinutes = 15L)
val coreUnitTestMethodTimeoutSeconds =
    resolveConfiguredUnitTestMethodTimeoutSeconds(
        providers = providers,
        defaultSeconds = DEFAULT_JVM_UNIT_TEST_METHOD_TIMEOUT_SECONDS,
    )
val coreTestMaxHeapSize =
    providers
        .gradleProperty("linkpoint.coreTestMaxHeapSize")
        .orNull
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: "1024m"

tasks.withType<Test>().configureEach {
    configureTestWorkerIsolation(
        test = this,
        forkEvery = configuredCoreTestForkEvery,
        maxMetaspaceSize = DEFAULT_JVM_UNIT_TEST_MAX_METASPACE_SIZE,
    )
}

tasks.test {
    enabled = hasUnitTestSources
    useJUnit()
    maxHeapSize = coreTestMaxHeapSize
    configureAdaptiveMaxParallelForks(this, configuredCoreTestMaxParallelForks, coreTestDefaultMaxForksCap)
    timeout.set(Duration.ofMinutes(coreUnitTestTimeoutMinutes))
    configureUnitTestMethodTimeoutWatchdog(
        test = this,
        thresholdSeconds = coreUnitTestMethodTimeoutSeconds,
    )
    testLogging {
        events(TestLogEvent.FAILED, TestLogEvent.SKIPPED)
        exceptionFormat = TestExceptionFormat.FULL
        showExceptions = true
        showCauses = true
        showStackTraces = true
    }
}

if (liveTest != null) {
    tasks.named("testClasses") {
        dependsOn("compileLiveTestKotlin")
    }
    tasks.named("check") {
        dependsOn("compileLiveTestKotlin")
    }
    val liveLatencyReportDir = layout.buildDirectory.dir("reports/live-latency")
    tasks.register<Test>("liveTest") {
        description = "Runs live simulator tests against a real OpenSim or Second Life grid."
        group = LifecycleBasePlugin.VERIFICATION_GROUP
        testClassesDirs = liveTest.output.classesDirs
        classpath = liveTest.runtimeClasspath
        useJUnit()
        maxHeapSize = "4g"
        // Serial: OpenSim/SL live tests share one simulator and avatar account,
        // so parallel forks collide with LoginFailure.
        maxParallelForks = 1
        timeout.set(Duration.ofMinutes(20))
        jvmArgumentProviders.add(LiveLatencyReportDirArgProvider(liveLatencyReportDir))
        doFirst {
            liveLatencyReportDir.get().asFile.mkdirs()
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

if (benchmarkTest != null) {
    tasks.named("testClasses") {
        dependsOn("compileBenchmarkTestKotlin")
    }
    tasks.named("check") {
        dependsOn("compileBenchmarkTestKotlin")
    }
    val rootProjectDir = isolated.rootProject.projectDirectory
    val coreBenchmarkReportDir =
        providers
            .gradleProperty("linkpoint.benchmark.reportDir")
            .map { rootProjectDir.dir(it) }
            .orElse(layout.buildDirectory.dir("reports/benchmarks"))
    tasks.register<Test>("benchmarkTest") {
        description = "Runs opt-in wall-clock microbenchmark tests for :core in isolation."
        group = LifecycleBasePlugin.VERIFICATION_GROUP
        testClassesDirs = benchmarkTest.output.classesDirs
        classpath = benchmarkTest.runtimeClasspath
        useJUnit()
        maxHeapSize = "2g"
        maxParallelForks = 1
        timeout.set(Duration.ofMinutes(10))
        outputs.upToDateWhen { false }
        jvmArgumentProviders.add(BenchmarkReportDirArgProvider(coreBenchmarkReportDir))
        doFirst {
            val reportDirFile = coreBenchmarkReportDir.get().asFile
            if (reportDirFile.isDirectory) {
                reportDirFile.listFiles { file -> file.isFile && file.name.endsWith(".json") }?.forEach { it.delete() }
            } else {
                reportDirFile.mkdirs()
            }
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

if (settingsTest != null) {
    tasks.named("testClasses") {
        dependsOn("compileSettingsTestKotlin")
    }
    tasks.named("check") {
        dependsOn("compileSettingsTestKotlin")
    }
    tasks.register<Test>("settingsTest") {
        description = "Runs Gradle settings.gradle.kts inclusion and configuration-cache tests in isolation."
        group = LifecycleBasePlugin.VERIFICATION_GROUP
        testClassesDirs = settingsTest.output.classesDirs
        classpath = settingsTest.runtimeClasspath
        useJUnit()
        maxHeapSize = coreTestMaxHeapSize
        maxParallelForks = 1
        timeout.set(Duration.ofMinutes(10))
        testLogging {
            events(TestLogEvent.FAILED, TestLogEvent.SKIPPED)
            exceptionFormat = TestExceptionFormat.FULL
            showExceptions = true
            showCauses = true
            showStackTraces = true
        }
    }
}
