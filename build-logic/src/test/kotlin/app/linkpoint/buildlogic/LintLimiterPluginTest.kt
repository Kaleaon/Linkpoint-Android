package app.linkpoint.buildlogic

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.testfixtures.ProjectBuilder
import org.gradle.testkit.runner.GradleRunner
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LintLimiterPluginTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun isLintTaskNameMatchesStandardAndVitalAnalysisAndReportTasks() {
        val expectedMatches = listOf(
            "lintAnalyze",
            "lintAnalyzeDebug",
            "lintAnalyzeRelease",
            "lintReport",
            "lintReportDebug",
            "lintReportRelease",
            "lintVitalAnalyze",
            "lintVitalAnalyzeRelease",
            "lintVitalReport",
            "lintVitalReportRelease",
        )
        for (taskName in expectedMatches) {
            assertTrue(
                "Expected LintLimiterPlugin.isLintTaskName to match $taskName",
                LintLimiterPlugin.isLintTaskName(taskName),
            )
        }
    }

    @Test
    fun isLintTaskNameExcludesNonAnalysisAndLifecycleTasks() {
        val expectedNonMatches = listOf(
            "lint",
            "lintDebug",
            "lintRelease",
            "lintVitalRelease",
            "lintFixDebug",
            "generateLintVitalReportModel",
            "compileDebugKotlin",
            "testDebugUnitTest",
            "assembleRelease",
        )
        for (taskName in expectedNonMatches) {
            assertFalse(
                "Expected LintLimiterPlugin.isLintTaskName not to match $taskName",
                LintLimiterPlugin.isLintTaskName(taskName),
            )
        }
    }

    @Test
    fun pluginAppliesCleanlyToProject() {
        val project = ProjectBuilder.builder().withName("lint-limiter-test").build()
        project.plugins.apply(LintLimiterPlugin::class.java)
        assertTrue(project.plugins.hasPlugin(LintLimiterPlugin::class.java))
    }

    @Test
    fun allFourteenLibrariesShareOneLibraryLintAnalysisLimiterWithConfiguredMax() {
        val libraryModules = listOf(
            "viewer-contracts",
            "world",
            "viewer-data",
            "media-audio",
            "viewer-host",
            "viewer-theme",
            "viewer-ui-state",
            "viewer-ui-components",
            "viewer-host-ui",
            "feature-build-studio",
            "feature-settings",
            "feature-inventory",
            "feature-social",
            "feature-world-tools",
        )
        val fixture = temporaryFolder.newFolder("shared-pool-14-libs")
        val descriptors = createPluginDescriptors(temporaryFolder.newFolder("descriptors-14-libs"))
        val includes = libraryModules.joinToString(", ") { "':$it'" }
        File(fixture, "settings.gradle").writeText(
            """
            rootProject.name = 'lint-shared-pool-14-libs'
            include $includes
            """.trimIndent(),
        )
        val checkDeps = libraryModules.joinToString(", ") { "':$it:verifyLimiter'" }
        File(fixture, "build.gradle").writeText(
            """
            tasks.register('verifyAllLibraries') {
                dependsOn $checkDeps
            }
            """.trimIndent(),
        )
        for (moduleName in libraryModules) {
            val moduleDir = File(fixture, moduleName).apply { check(mkdirs()) }
            File(moduleDir, "build.gradle").writeText(
                """
                plugins {
                    id 'com.android.library'
                    id 'linkpoint.lint-limiter'
                }
                tasks.register('lintAnalyzeDebug') {}
                tasks.register('lintReportDebug') {}
                tasks.register('verifyLimiter') {
                    def registrations = gradle.sharedServices.registrations
                    def limiterNames = registrations.names.findAll { it.startsWith('libraryLintAnalysisLimiter') }
                    def registration = registrations.findByName('${LintLimiterPlugin.LIBRARY_LINT_ANALYSIS_LIMITER_NAME}')
                    if (registration == null) {
                        throw new GradleException('Missing shared libraryLintAnalysisLimiter registration in ' + project.path)
                    }
                    def configuredMax = registration.maxParallelUsages.orNull
                    def lintAnalyze = tasks.named('lintAnalyzeDebug').get()
                    def lintReport = tasks.named('lintReportDebug').get()
                    def analyzeServices = lintAnalyze.requiredServices.getElements().collect { it.name }
                    def reportServices = lintReport.requiredServices.getElements().collect { it.name }
                    doLast {
                        println("MODULE=" + project.path + " NAMES=" + limiterNames + " MAX=" + configuredMax + " ANALYZE=" + analyzeServices + " REPORT=" + reportServices)
                    }
                }
                """.trimIndent(),
            )
        }

        val configuredMax = 3
        val result = GradleRunner.create()
            .withProjectDir(fixture)
            .withPluginClasspath(pluginClasspath(descriptors))
            .withArguments(
                "verifyAllLibraries",
                "--offline",
                "--no-configuration-cache",
                "-Dorg.gradle.unsafe.isolated-projects=false",
                "-Dorg.gradle.jvmargs=-Xmx384m",
                "-Plinkpoint.maxConcurrentLibraryLintModules=$configuredMax",
                "--console=plain",
            )
            .build()
        assertTrue(result.output, result.output.contains("BUILD SUCCESSFUL"))
        for (moduleName in libraryModules) {
            val expectedLine =
                "MODULE=:$moduleName NAMES=[${LintLimiterPlugin.LIBRARY_LINT_ANALYSIS_LIMITER_NAME}] " +
                    "MAX=$configuredMax " +
                    "ANALYZE=[${LintLimiterPlugin.LIBRARY_LINT_ANALYSIS_LIMITER_NAME}] " +
                    "REPORT=[${LintLimiterPlugin.LIBRARY_LINT_ANALYSIS_LIMITER_NAME}]"
            assertTrue(
                "Expected '$expectedLine' in Gradle output:\n${result.output}",
                result.output.contains(expectedLine),
            )
        }
    }

    @Test
    fun isolatedProjectSharedPoolDynamicallyBalancesLibrariesWithinConfiguredCap() {
        val fixture = temporaryFolder.newFolder("lint-dynamic-pool-fixture")
        val descriptors = createPluginDescriptors(temporaryFolder.newFolder("descriptors-pool"))
        File(fixture, "settings.gradle").writeText(
            """
            rootProject.name = 'lint-shared-pool-scheduling'
            include ':viewer-contracts', ':world', ':viewer-data'
            """.trimIndent(),
        )
        File(fixture, "build.gradle").writeText(
            """
            tasks.register('allLibraryLint') {
                dependsOn ':viewer-contracts:lintAnalyzeDebug', ':world:lintAnalyzeDebug', ':viewer-data:lintAnalyzeDebug'
            }
            """.trimIndent(),
        )
        // :viewer-contracts and :world previously hashed into the same static slot at cap=2;
        // with one shared pool of maxParallelUsages=2, both short modules run while the long
        // module occupies the other slot, and peak concurrency never exceeds 2.
        writeModule(fixture, "viewer-contracts", "library", 2_500L)
        writeModule(fixture, "world", "library", 350L)
        writeModule(fixture, "viewer-data", "library", 350L)

        val result = GradleRunner.create()
            .withProjectDir(fixture)
            .withPluginClasspath(pluginClasspath(descriptors))
            .withArguments(
                "allLibraryLint",
                "--offline",
                "--configuration-cache",
                "--parallel",
                "--max-workers=4",
                "-Dorg.gradle.unsafe.isolated-projects=true",
                "-Dorg.gradle.jvmargs=-Xmx384m",
                "-Plinkpoint.maxConcurrentLibraryLintModules=2",
                "--rerun-tasks",
                "--console=plain",
            )
            .build()
        assertTrue(result.output, result.output.contains("BUILD SUCCESSFUL"))

        val contractsSpan = span(fixture, "viewer-contracts")
        val worldSpan = span(fixture, "world")
        val dataSpan = span(fixture, "viewer-data")
        val allSpans = listOf(contractsSpan, worldSpan, dataSpan)

        assertTrue(
            "Shared pool with cap=2 must allow parallel library lint",
            contractsSpan.overlaps(worldSpan) || contractsSpan.overlaps(dataSpan),
        )
        assertTrue(
            "Peak concurrent library lint tasks must not exceed configuredMax=2",
            maxConcurrent(allSpans) <= 2,
        )
    }

    @Test
    fun isolatedProjectDefaultCapKeepsAppAndLibraryLintMutuallyExclusive() {
        val fixture = temporaryFolder.newFolder("lint-app-exclusive-fixture")
        val descriptors = createPluginDescriptors(temporaryFolder.newFolder("descriptors-exclusive"))
        File(fixture, "settings.gradle").writeText(
            """
            rootProject.name = 'lint-app-exclusive-scheduling'
            include ':app', ':viewer-contracts', ':viewer-data'
            """.trimIndent(),
        )
        File(fixture, "build.gradle").writeText(
            """
            tasks.register('allLint') {
                dependsOn ':viewer-contracts:lintAnalyzeDebug', ':viewer-data:lintAnalyzeDebug',
                    ':app:lintAnalyzeDebug', ':app:lintVitalAnalyzeRelease'
            }
            """.trimIndent(),
        )
        writeModule(fixture, "viewer-contracts", "library", 350L)
        writeModule(fixture, "viewer-data", "library", 350L)
        writeModule(fixture, "app", "application", 350L, includeVital = true)

        val result = GradleRunner.create()
            .withProjectDir(fixture)
            .withPluginClasspath(pluginClasspath(descriptors))
            .withArguments(
                "allLint",
                "--offline",
                "--configuration-cache",
                "--parallel",
                "--max-workers=4",
                "-Dorg.gradle.unsafe.isolated-projects=true",
                "-Dorg.gradle.jvmargs=-Xmx384m",
                "--rerun-tasks",
                "--console=plain",
            )
            .build()
        assertTrue(result.output, result.output.contains("BUILD SUCCESSFUL"))

        val libraries = listOf(span(fixture, "viewer-contracts"), span(fixture, "viewer-data"))
        val appSpans = listOf(span(fixture, "app"), span(fixture, "app", "lintVitalAnalyzeRelease"))
        assertFalse("App lint tasks must not overlap each other", appSpans[0].overlaps(appSpans[1]))
        for (app in appSpans) {
            assertFalse("App lint must not overlap library lint at default cap=1", libraries.any(app::overlaps))
        }
    }

    private fun createPluginDescriptors(descriptors: File): File {
        val pluginDescriptors = File(descriptors, "META-INF/gradle-plugins").apply {
            check(mkdirs())
        }
        mapOf(
            "com.android.application" to FakeLintApplicationPlugin::class.java,
            "com.android.library" to FakeLintLibraryPlugin::class.java,
            "linkpoint.lint-limiter" to LintLimiterPlugin::class.java,
        ).forEach { (id, type) ->
            File(pluginDescriptors, "$id.properties").writeText("implementation-class=${type.name}\n")
        }
        return descriptors
    }

    private fun pluginClasspath(descriptors: File): List<File> = listOf(
        File(LintLimiterPlugin::class.java.protectionDomain.codeSource.location.toURI()),
        File(FakeLintApplicationPlugin::class.java.protectionDomain.codeSource.location.toURI()),
        descriptors,
    ).distinct()

    private fun maxConcurrent(spans: List<Span>): Int {
        val events = spans.flatMap { listOf(it.start to 1, it.end to -1) }
            .sortedWith(compareBy<Pair<Long, Int>> { it.first }.thenBy { it.second })
        var active = 0
        var peak = 0
        for ((_, delta) in events) {
            active += delta
            if (active > peak) {
                peak = active
            }
        }
        return peak
    }

    private fun writeModule(
        root: File,
        name: String,
        androidKind: String,
        durationMs: Long,
        includeVital: Boolean = false,
    ) {
        val module = File(root, name).apply { check(mkdirs()) }
        val taskNames = if (includeVital) {
            "'lintAnalyzeDebug', 'lintVitalAnalyzeRelease'"
        } else {
            "'lintAnalyzeDebug'"
        }
        File(module, "build.gradle").writeText(
            """
            plugins {
                id 'com.android.$androidKind'
                id 'linkpoint.lint-limiter'
            }
            abstract class TimedLintTask extends DefaultTask {
                @Input abstract Property<Long> getDurationMs()
                @OutputFile abstract RegularFileProperty getSpanFile()
                @TaskAction void record() {
                    long begin = System.nanoTime()
                    Thread.sleep(durationMs.get())
                    long end = System.nanoTime()
                    spanFile.get().asFile.parentFile.mkdirs()
                    spanFile.get().asFile.text = begin + ' ' + end
                }
            }
            [$taskNames].each { taskName ->
                tasks.register(taskName, TimedLintTask) {
                    durationMs.set(${durationMs}L)
                    spanFile.set(layout.buildDirectory.file(taskName + '.txt'))
                }
            }
            """.trimIndent(),
        )
    }

    private data class Span(
        val start: Long,
        val end: Long,
    ) {
        fun overlaps(other: Span): Boolean = maxOf(start, other.start) < minOf(end, other.end)
    }

    private fun span(
        fixture: File,
        module: String,
        task: String = "lintAnalyzeDebug",
    ): Span {
        val times = File(fixture, "$module/build/$task.txt").readText().trim().split(" ").map(String::toLong)
        return Span(times[0], times[1])
    }
}

// Distinct plugin classes are important: Gradle recognizes plugin identities by
// implementation class, so a single shared fake class could serialize all tasks.
class FakeLintApplicationPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        // Only supplies the Android application plugin identity.
    }
}

class FakeLintLibraryPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        // Only supplies the Android library plugin identity.
    }
}
