package app.linkpoint.buildlogic

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.testfixtures.ProjectBuilder
import org.gradle.testkit.runner.GradleRunner
import org.junit.Assert.assertEquals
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
    fun allConfiguredLibrarySlotsAreCoveredByApp() {
        val libraryPaths = listOf(
            ":viewer-contracts",
            ":world",
            ":viewer-data",
            ":media-audio",
            ":viewer-host",
            ":viewer-theme",
            ":viewer-ui-state",
        )
        assertEquals(0, LibraryLintSlots.forProject(":viewer-contracts", 2))
        assertEquals(1, LibraryLintSlots.forProject(":viewer-data", 2))
        for (configured in listOf(1, 2, 3, 32, Int.MAX_VALUE)) {
            for (path in libraryPaths) {
                val slot = LibraryLintSlots.forProject(path, configured)
                assertTrue(slot in 0 until LibraryLintSlots.count(configured))
                assertTrue(slot in LibraryLintSlots.appSlots())
            }
        }
        assertEquals("libraryLintAnalysisLimiter", LibraryLintSlots.name(0))
        assertEquals(
            LibraryLintSlots.MAX_SLOTS,
            LibraryLintSlots.appSlots().map(LibraryLintSlots::name).toSet().size,
        )
    }

    @Test
    fun isolatedProjectSchedulerKeepsLibrariesParallelAndAppExclusive() {
        val fixture = temporaryFolder.newFolder("lint-fixture")
        val descriptors = temporaryFolder.newFolder("descriptors")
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
        File(fixture, "settings.gradle").writeText(
            """
            rootProject.name = 'lint-slot-scheduling'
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
        writeModule(fixture, "viewer-contracts", "library", 3_000L)
        writeModule(fixture, "viewer-data", "library", 350L)
        writeModule(fixture, "app", "application", 1_000L, includeVital = true)

        val classpath = listOf(
            File(LintLimiterPlugin::class.java.protectionDomain.codeSource.location.toURI()),
            File(FakeLintApplicationPlugin::class.java.protectionDomain.codeSource.location.toURI()),
            descriptors,
        ).distinct()
        val runner = GradleRunner.create()
            .withProjectDir(fixture)
            .withPluginClasspath(classpath)
            .withArguments(
                "allLint",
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
        val result = runner.build()
        assertTrue(result.output, result.output.contains("BUILD SUCCESSFUL"))

        val libraries = listOf(span(fixture, "viewer-contracts"), span(fixture, "viewer-data"))
        assertTrue("Distinct library slots must allow parallel lint", libraries[0].overlaps(libraries[1]))
        for (app in listOf(span(fixture, "app"), span(fixture, "app", "lintVitalAnalyzeRelease"))) {
            assertFalse("App lint must not overlap library lint", libraries.any(app::overlaps))
        }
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
