package app.linkpoint.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Behavioral regression tests for conditional module inclusion and import-build guards in root
 * `settings.gradle.kts` and module Gradle scripts.
 *
 * Runs the repository's Gradle wrapper against isolated temporary project directories containing
 * a copy of root `settings.gradle.kts` to verify:
 *  - slim checkouts without `mockgrid/` configure cleanly with `:core` only in JVM-only mode,
 *  - a regular file named `mockgrid`, `viewer-contracts/src/test`, `world/src/test`, `viewer-data/src/test`, `media-audio/src/test`,
 *    or `viewer-host/src/test` does not trigger inclusion or a Gradle failure,
 *  - full checkouts include `:core`, `:mockgrid`, `:viewer-contracts`, `:world`, `:viewer-data`, `:media-audio`, `:viewer-host`, `:app`, `:wear`,
 *    and `:macrobenchmark`,
 *  - a `viewer-contracts/src/test`, `world/src/test`, `viewer-data/src/test`, `media-audio/src/test`, or `viewer-host/src/test` directory disables import mode
 *    even without `mockgrid/`,
 *  - `-Plinkpoint.importBuild=true` overrides local test suites and excludes `:mockgrid`, `:wear`, and `:macrobenchmark`,
 *  - Gradle configuration cache invalidates when `mockgrid/` is added or removed between runs, and
 *  - all nine Gradle scripts share the same eight `hasLocalTestSuites` directory markers.
 */
class SettingsGradleInclusionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun slimLayoutWithoutMockgridConfiguresCoreOnly() {
        val projectDir = createProjectLayout(includeMockgridDir = false)

        val result = runGradleProjects(projectDir)

        assertEquals("Expected Gradle projects to succeed on slim layout:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertFalse("Expected :mockgrid to be excluded:\n${result.output}", result.output.contains("Project ':mockgrid'"))
    }

    @Test
    fun regularFileNamedMockgridDoesNotFailConfiguration() {
        val projectDir = createProjectLayout(includeMockgridDir = false)
        projectDir.resolve("mockgrid").writeText("not a directory\n")

        val result = runGradleProjects(projectDir)

        assertEquals("Expected Gradle projects to succeed when mockgrid is a regular file:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertFalse("Expected :mockgrid to be excluded:\n${result.output}", result.output.contains("Project ':mockgrid'"))
    }

    @Test
    fun fullLayoutWithMockgridIncludesCoreAndMockgrid() {
        val projectDir = createProjectLayout(includeMockgridDir = true)

        val result = runGradleProjects(projectDir)

        assertEquals("Expected Gradle projects to succeed on full layout:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :mockgrid to be included:\n${result.output}", result.output.contains("Project ':mockgrid'"))
    }

    @Test
    fun fullNonJvmLayoutIncludesAllModules() {
        val projectDir =
            createProjectLayout(
                includeMockgridDir = true,
                includeWorldDir = true,
                includeAppDir = true,
                includeWearDir = true,
                includeMacrobenchmarkDir = true,
            )

        val result = runGradleProjects(projectDir, jvmOnly = false)

        assertEquals("Expected Gradle projects to succeed on full non-JVM layout:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :mockgrid to be included:\n${result.output}", result.output.contains("Project ':mockgrid'"))
        assertTrue("Expected :viewer-contracts to be included:\n${result.output}", result.output.contains("Project ':viewer-contracts'"))
        assertTrue("Expected :world to be included:\n${result.output}", result.output.contains("Project ':world'"))
        assertTrue("Expected :viewer-data to be included:\n${result.output}", result.output.contains("Project ':viewer-data'"))
        assertTrue("Expected :media-audio to be included:\n${result.output}", result.output.contains("Project ':media-audio'"))
        assertTrue("Expected :viewer-host to be included:\n${result.output}", result.output.contains("Project ':viewer-host'"))
        assertTrue("Expected :app to be included:\n${result.output}", result.output.contains("Project ':app'"))
        assertTrue("Expected :wear to be included:\n${result.output}", result.output.contains("Project ':wear'"))
        assertTrue("Expected :macrobenchmark to be included:\n${result.output}", result.output.contains("Project ':macrobenchmark'"))
    }

    @Test
    fun worldTestDirectoryDisablesImportModeInNonJvmLayout() {
        val projectDir =
            createProjectLayout(
                includeMockgridDir = false,
                includeWorldDir = true,
                includeAppDir = true,
                includeWearDir = true,
                includeMacrobenchmarkDir = true,
                includeWorldTestDir = true,
            )

        val result = runGradleProjects(projectDir, jvmOnly = false)

        assertEquals("Expected Gradle projects to succeed when world/src/test exists:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :world to be included:\n${result.output}", result.output.contains("Project ':world'"))
        assertTrue("Expected :app to be included:\n${result.output}", result.output.contains("Project ':app'"))
        assertTrue("Expected :wear to be included when world/src/test disables import mode:\n${result.output}", result.output.contains("Project ':wear'"))
        assertTrue("Expected :macrobenchmark to be included when world/src/test disables import mode:\n${result.output}", result.output.contains("Project ':macrobenchmark'"))
        assertFalse("Expected :mockgrid to be excluded when mockgrid/ is absent:\n${result.output}", result.output.contains("Project ':mockgrid'"))
    }

    @Test
    fun regularFileNamedWorldTestDoesNotDisableImportMode() {
        val projectDir =
            createProjectLayout(
                includeMockgridDir = false,
                includeWorldDir = true,
                includeAppDir = true,
                includeWearDir = true,
                includeMacrobenchmarkDir = true,
            )
        val worldSrcDir = projectDir.resolve("world/src")
        assertTrue("Failed to create world/src directory", worldSrcDir.mkdirs())
        worldSrcDir.resolve("test").writeText("not a directory\n")

        val result = runGradleProjects(projectDir, jvmOnly = false)

        assertEquals("Expected Gradle projects to succeed when world/src/test is a regular file:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :world to be included:\n${result.output}", result.output.contains("Project ':world'"))
        assertTrue("Expected :app to be included:\n${result.output}", result.output.contains("Project ':app'"))
        assertFalse("Expected :wear to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':wear'"))
        assertFalse("Expected :macrobenchmark to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':macrobenchmark'"))
        assertFalse("Expected :mockgrid to remain excluded:\n${result.output}", result.output.contains("Project ':mockgrid'"))
    }

    @Test
    fun viewerDataTestDirectoryDisablesImportModeInNonJvmLayout() {
        val projectDir =
            createProjectLayout(
                includeMockgridDir = false,
                includeWorldDir = true,
                includeAppDir = true,
                includeWearDir = true,
                includeMacrobenchmarkDir = true,
                includeViewerDataTestDir = true,
            )

        val result = runGradleProjects(projectDir, jvmOnly = false)

        assertEquals("Expected Gradle projects to succeed when viewer-data/src/test exists:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :world to be included:\n${result.output}", result.output.contains("Project ':world'"))
        assertTrue("Expected :viewer-data to be included:\n${result.output}", result.output.contains("Project ':viewer-data'"))
        assertTrue("Expected :media-audio to be included:\n${result.output}", result.output.contains("Project ':media-audio'"))
        assertTrue("Expected :app to be included:\n${result.output}", result.output.contains("Project ':app'"))
        assertTrue("Expected :wear to be included when viewer-data/src/test disables import mode:\n${result.output}", result.output.contains("Project ':wear'"))
        assertTrue("Expected :macrobenchmark to be included when viewer-data/src/test disables import mode:\n${result.output}", result.output.contains("Project ':macrobenchmark'"))
        assertFalse("Expected :mockgrid to be excluded when mockgrid/ is absent:\n${result.output}", result.output.contains("Project ':mockgrid'"))
    }

    @Test
    fun regularFileNamedViewerDataTestDoesNotDisableImportMode() {
        val projectDir =
            createProjectLayout(
                includeMockgridDir = false,
                includeWorldDir = true,
                includeAppDir = true,
                includeWearDir = true,
                includeMacrobenchmarkDir = true,
            )
        val viewerDataSrcDir = projectDir.resolve("viewer-data/src")
        assertTrue("Failed to create viewer-data/src directory", viewerDataSrcDir.mkdirs())
        viewerDataSrcDir.resolve("test").writeText("not a directory\n")

        val result = runGradleProjects(projectDir, jvmOnly = false)

        assertEquals("Expected Gradle projects to succeed when viewer-data/src/test is a regular file:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :world to be included:\n${result.output}", result.output.contains("Project ':world'"))
        assertTrue("Expected :viewer-data to be included:\n${result.output}", result.output.contains("Project ':viewer-data'"))
        assertTrue("Expected :media-audio to be included:\n${result.output}", result.output.contains("Project ':media-audio'"))
        assertTrue("Expected :app to be included:\n${result.output}", result.output.contains("Project ':app'"))
        assertFalse("Expected :wear to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':wear'"))
        assertFalse("Expected :macrobenchmark to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':macrobenchmark'"))
        assertFalse("Expected :mockgrid to remain excluded:\n${result.output}", result.output.contains("Project ':mockgrid'"))
    }

    @Test
    fun mediaAudioTestDirectoryDisablesImportModeInNonJvmLayout() {
        val projectDir =
            createProjectLayout(
                includeMockgridDir = false,
                includeWorldDir = true,
                includeAppDir = true,
                includeWearDir = true,
                includeMacrobenchmarkDir = true,
                includeMediaAudioTestDir = true,
            )

        val result = runGradleProjects(projectDir, jvmOnly = false)

        assertEquals("Expected Gradle projects to succeed when media-audio/src/test exists:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :world to be included:\n${result.output}", result.output.contains("Project ':world'"))
        assertTrue("Expected :viewer-data to be included:\n${result.output}", result.output.contains("Project ':viewer-data'"))
        assertTrue("Expected :media-audio to be included:\n${result.output}", result.output.contains("Project ':media-audio'"))
        assertTrue("Expected :app to be included:\n${result.output}", result.output.contains("Project ':app'"))
        assertTrue("Expected :wear to be included when media-audio/src/test disables import mode:\n${result.output}", result.output.contains("Project ':wear'"))
        assertTrue("Expected :macrobenchmark to be included when media-audio/src/test disables import mode:\n${result.output}", result.output.contains("Project ':macrobenchmark'"))
        assertFalse("Expected :mockgrid to be excluded when mockgrid/ is absent:\n${result.output}", result.output.contains("Project ':mockgrid'"))
    }

    @Test
    fun regularFileNamedMediaAudioTestDoesNotDisableImportMode() {
        val projectDir =
            createProjectLayout(
                includeMockgridDir = false,
                includeWorldDir = true,
                includeAppDir = true,
                includeWearDir = true,
                includeMacrobenchmarkDir = true,
            )
        val mediaAudioSrcDir = projectDir.resolve("media-audio/src")
        assertTrue("Failed to create media-audio/src directory", mediaAudioSrcDir.mkdirs())
        mediaAudioSrcDir.resolve("test").writeText("not a directory\n")

        val result = runGradleProjects(projectDir, jvmOnly = false)

        assertEquals("Expected Gradle projects to succeed when media-audio/src/test is a regular file:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :world to be included:\n${result.output}", result.output.contains("Project ':world'"))
        assertTrue("Expected :viewer-data to be included:\n${result.output}", result.output.contains("Project ':viewer-data'"))
        assertTrue("Expected :media-audio to be included:\n${result.output}", result.output.contains("Project ':media-audio'"))
        assertTrue("Expected :app to be included:\n${result.output}", result.output.contains("Project ':app'"))
        assertFalse("Expected :wear to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':wear'"))
        assertFalse("Expected :macrobenchmark to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':macrobenchmark'"))
        assertFalse("Expected :mockgrid to remain excluded:\n${result.output}", result.output.contains("Project ':mockgrid'"))
    }

    @Test
    fun viewerContractsTestDirectoryDisablesImportModeInNonJvmLayout() {
        val projectDir =
            createProjectLayout(
                includeMockgridDir = false,
                includeWorldDir = true,
                includeAppDir = true,
                includeWearDir = true,
                includeMacrobenchmarkDir = true,
                includeViewerContractsTestDir = true,
            )

        val result = runGradleProjects(projectDir, jvmOnly = false)

        assertEquals("Expected Gradle projects to succeed when viewer-contracts/src/test exists:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :viewer-contracts to be included:\n${result.output}", result.output.contains("Project ':viewer-contracts'"))
        assertTrue("Expected :world to be included:\n${result.output}", result.output.contains("Project ':world'"))
        assertTrue("Expected :app to be included:\n${result.output}", result.output.contains("Project ':app'"))
        assertTrue("Expected :wear to be included when viewer-contracts/src/test disables import mode:\n${result.output}", result.output.contains("Project ':wear'"))
        assertTrue("Expected :macrobenchmark to be included when viewer-contracts/src/test disables import mode:\n${result.output}", result.output.contains("Project ':macrobenchmark'"))
        assertFalse("Expected :mockgrid to be excluded when mockgrid/ is absent:\n${result.output}", result.output.contains("Project ':mockgrid'"))
    }

    @Test
    fun regularFileNamedViewerContractsTestDoesNotDisableImportMode() {
        val projectDir =
            createProjectLayout(
                includeMockgridDir = false,
                includeWorldDir = true,
                includeAppDir = true,
                includeWearDir = true,
                includeMacrobenchmarkDir = true,
            )
        val viewerContractsSrcDir = projectDir.resolve("viewer-contracts/src")
        assertTrue("Failed to create viewer-contracts/src directory", viewerContractsSrcDir.mkdirs())
        viewerContractsSrcDir.resolve("test").writeText("not a directory\n")

        val result = runGradleProjects(projectDir, jvmOnly = false)

        assertEquals("Expected Gradle projects to succeed when viewer-contracts/src/test is a regular file:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :viewer-contracts to be included:\n${result.output}", result.output.contains("Project ':viewer-contracts'"))
        assertTrue("Expected :world to be included:\n${result.output}", result.output.contains("Project ':world'"))
        assertTrue("Expected :app to be included:\n${result.output}", result.output.contains("Project ':app'"))
        assertFalse("Expected :wear to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':wear'"))
        assertFalse("Expected :macrobenchmark to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':macrobenchmark'"))
        assertFalse("Expected :mockgrid to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':mockgrid'"))
    }

    @Test
    fun viewerHostTestDirectoryDisablesImportModeInNonJvmLayout() {
        val projectDir =
            createProjectLayout(
                includeMockgridDir = false,
                includeWorldDir = true,
                includeAppDir = true,
                includeWearDir = true,
                includeMacrobenchmarkDir = true,
                includeViewerHostTestDir = true,
            )

        val result = runGradleProjects(projectDir, jvmOnly = false)

        assertEquals("Expected Gradle projects to succeed when viewer-host/src/test exists:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :world to be included:\n${result.output}", result.output.contains("Project ':world'"))
        assertTrue("Expected :viewer-data to be included:\n${result.output}", result.output.contains("Project ':viewer-data'"))
        assertTrue("Expected :media-audio to be included:\n${result.output}", result.output.contains("Project ':media-audio'"))
        assertTrue("Expected :viewer-host to be included:\n${result.output}", result.output.contains("Project ':viewer-host'"))
        assertTrue("Expected :app to be included:\n${result.output}", result.output.contains("Project ':app'"))
        assertTrue("Expected :wear to be included when viewer-host/src/test disables import mode:\n${result.output}", result.output.contains("Project ':wear'"))
        assertTrue("Expected :macrobenchmark to be included when viewer-host/src/test disables import mode:\n${result.output}", result.output.contains("Project ':macrobenchmark'"))
        assertFalse("Expected :mockgrid to be excluded when mockgrid/ is absent:\n${result.output}", result.output.contains("Project ':mockgrid'"))
    }

    @Test
    fun regularFileNamedViewerHostTestDoesNotDisableImportMode() {
        val projectDir =
            createProjectLayout(
                includeMockgridDir = false,
                includeWorldDir = true,
                includeAppDir = true,
                includeWearDir = true,
                includeMacrobenchmarkDir = true,
            )
        val viewerHostSrcDir = projectDir.resolve("viewer-host/src")
        assertTrue("Failed to create viewer-host/src directory", viewerHostSrcDir.mkdirs())
        viewerHostSrcDir.resolve("test").writeText("not a directory\n")

        val result = runGradleProjects(projectDir, jvmOnly = false)

        assertEquals("Expected Gradle projects to succeed when viewer-host/src/test is a regular file:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :world to be included:\n${result.output}", result.output.contains("Project ':world'"))
        assertTrue("Expected :viewer-data to be included:\n${result.output}", result.output.contains("Project ':viewer-data'"))
        assertTrue("Expected :media-audio to be included:\n${result.output}", result.output.contains("Project ':media-audio'"))
        assertTrue("Expected :viewer-host to be included:\n${result.output}", result.output.contains("Project ':viewer-host'"))
        assertTrue("Expected :app to be included:\n${result.output}", result.output.contains("Project ':app'"))
        assertFalse("Expected :wear to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':wear'"))
        assertFalse("Expected :macrobenchmark to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':macrobenchmark'"))
        assertFalse("Expected :mockgrid to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':mockgrid'"))
    }

    @Test
    fun explicitImportBuildOverridesLocalTestSuites() {
        val projectDir =
            createProjectLayout(
                includeMockgridDir = true,
                includeWorldDir = true,
                includeAppDir = true,
                includeWearDir = true,
                includeMacrobenchmarkDir = true,
                includeWorldTestDir = true,
            )

        val result = runGradleProjects(projectDir, jvmOnly = false, importBuild = true)

        assertEquals("Expected Gradle projects to succeed with -Plinkpoint.importBuild=true:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :world to be included:\n${result.output}", result.output.contains("Project ':world'"))
        assertTrue("Expected :app to be included:\n${result.output}", result.output.contains("Project ':app'"))
        assertFalse("Expected :mockgrid to be excluded under importBuild=true:\n${result.output}", result.output.contains("Project ':mockgrid'"))
        assertFalse("Expected :wear to be excluded under importBuild=true:\n${result.output}", result.output.contains("Project ':wear'"))
        assertFalse("Expected :macrobenchmark to be excluded under importBuild=true:\n${result.output}", result.output.contains("Project ':macrobenchmark'"))
    }

    @Test
    fun allNineGradleScriptsCheckAllEightLocalTestSuiteMarkers() {
        val repoRoot = resolveRepoRoot()
        val expectedMarkersByScript =
            mapOf(
                "settings.gradle.kts" to
                    listOf(
                        """file("app/src/test").isDirectory""",
                        """file("viewer-contracts/src/test").isDirectory""",
                        """file("world/src/test").isDirectory""",
                        """file("viewer-data/src/test").isDirectory""",
                        """file("media-audio/src/test").isDirectory""",
                        """file("viewer-host/src/test").isDirectory""",
                        """file("core/src/test").isDirectory""",
                        """file("mockgrid").isDirectory""",
                    ),
                "build.gradle.kts" to
                    listOf(
                        """dir("app/src/test").asFile.isDirectory""",
                        """dir("viewer-contracts/src/test").asFile.isDirectory""",
                        """dir("world/src/test").asFile.isDirectory""",
                        """dir("viewer-data/src/test").asFile.isDirectory""",
                        """dir("media-audio/src/test").asFile.isDirectory""",
                        """dir("viewer-host/src/test").asFile.isDirectory""",
                        """dir("core/src/test").asFile.isDirectory""",
                        """dir("mockgrid").asFile.isDirectory""",
                    ),
                "core/build.gradle.kts" to
                    listOf(
                        """dir("app/src/test").asFile.isDirectory""",
                        """dir("viewer-contracts/src/test").asFile.isDirectory""",
                        """dir("world/src/test").asFile.isDirectory""",
                        """dir("viewer-data/src/test").asFile.isDirectory""",
                        """dir("media-audio/src/test").asFile.isDirectory""",
                        """dir("viewer-host/src/test").asFile.isDirectory""",
                        """dir("core/src/test").asFile.isDirectory""",
                        """dir("mockgrid").asFile.isDirectory""",
                    ),
                "viewer-contracts/build.gradle.kts" to
                    listOf(
                        """dir("app/src/test").asFile.isDirectory""",
                        """layout.projectDirectory.dir("src/test").asFile.isDirectory""",
                        """dir("world/src/test").asFile.isDirectory""",
                        """dir("viewer-data/src/test").asFile.isDirectory""",
                        """dir("media-audio/src/test").asFile.isDirectory""",
                        """dir("viewer-host/src/test").asFile.isDirectory""",
                        """dir("core/src/test").asFile.isDirectory""",
                        """dir("mockgrid").asFile.isDirectory""",
                    ),
                "world/build.gradle.kts" to
                    listOf(
                        """dir("app/src/test").asFile.isDirectory""",
                        """dir("viewer-contracts/src/test").asFile.isDirectory""",
                        """layout.projectDirectory.dir("src/test").asFile.isDirectory""",
                        """dir("viewer-data/src/test").asFile.isDirectory""",
                        """dir("media-audio/src/test").asFile.isDirectory""",
                        """dir("viewer-host/src/test").asFile.isDirectory""",
                        """dir("core/src/test").asFile.isDirectory""",
                        """dir("mockgrid").asFile.isDirectory""",
                    ),
                "viewer-data/build.gradle.kts" to
                    listOf(
                        """dir("app/src/test").asFile.isDirectory""",
                        """dir("viewer-contracts/src/test").asFile.isDirectory""",
                        """dir("world/src/test").asFile.isDirectory""",
                        """layout.projectDirectory.dir("src/test").asFile.isDirectory""",
                        """dir("media-audio/src/test").asFile.isDirectory""",
                        """dir("viewer-host/src/test").asFile.isDirectory""",
                        """dir("core/src/test").asFile.isDirectory""",
                        """dir("mockgrid").asFile.isDirectory""",
                    ),
                "media-audio/build.gradle.kts" to
                    listOf(
                        """dir("app/src/test").asFile.isDirectory""",
                        """dir("viewer-contracts/src/test").asFile.isDirectory""",
                        """dir("world/src/test").asFile.isDirectory""",
                        """dir("viewer-data/src/test").asFile.isDirectory""",
                        """layout.projectDirectory.dir("src/test").asFile.isDirectory""",
                        """dir("viewer-host/src/test").asFile.isDirectory""",
                        """dir("core/src/test").asFile.isDirectory""",
                        """dir("mockgrid").asFile.isDirectory""",
                    ),
                "viewer-host/build.gradle.kts" to
                    listOf(
                        """dir("app/src/test").asFile.isDirectory""",
                        """dir("viewer-contracts/src/test").asFile.isDirectory""",
                        """dir("world/src/test").asFile.isDirectory""",
                        """dir("viewer-data/src/test").asFile.isDirectory""",
                        """dir("media-audio/src/test").asFile.isDirectory""",
                        """layout.projectDirectory.dir("src/test").asFile.isDirectory""",
                        """dir("core/src/test").asFile.isDirectory""",
                        """dir("mockgrid").asFile.isDirectory""",
                    ),
                "app/build.gradle.kts" to
                    listOf(
                        """dir("app/src/test").asFile.isDirectory""",
                        """dir("viewer-contracts/src/test").asFile.isDirectory""",
                        """dir("world/src/test").asFile.isDirectory""",
                        """dir("viewer-data/src/test").asFile.isDirectory""",
                        """dir("media-audio/src/test").asFile.isDirectory""",
                        """dir("viewer-host/src/test").asFile.isDirectory""",
                        """dir("core/src/test").asFile.isDirectory""",
                        """dir("mockgrid").asFile.isDirectory""",
                    ),
            )

        for ((relativePath, expectedMarkers) in expectedMarkersByScript) {
            val scriptFile = repoRoot.resolve(relativePath)
            assertTrue("Expected Gradle script at $relativePath", scriptFile.isFile)
            val content = scriptFile.readText(Charsets.UTF_8)
            val startIndex = content.indexOf("val hasLocalTestSuites =")
            assertTrue("Expected hasLocalTestSuites definition in $relativePath", startIndex >= 0)
            val endIndex = content.indexOf("val isImportBuild =", startIndex)
            assertTrue("Expected isImportBuild definition after hasLocalTestSuites in $relativePath", endIndex > startIndex)
            val guardBlock = content.substring(startIndex, endIndex)

            for (marker in expectedMarkers) {
                assertTrue(
                    "Expected $relativePath hasLocalTestSuites to contain $marker, got:\n$guardBlock",
                    guardBlock.contains(marker),
                )
            }
        }
    }

    @Test
    fun configurationCacheInvalidatesWhenMockgridDirectoryChanges() {
        val projectDir = createProjectLayout(includeMockgridDir = false)

        val slimFirst = runGradleProjects(projectDir, enableConfigurationCache = true)
        assertEquals("Expected initial slim run to succeed:\n${slimFirst.output}", 0, slimFirst.exitCode)
        assertFalse("Expected :mockgrid excluded on initial slim run:\n${slimFirst.output}", slimFirst.output.contains("Project ':mockgrid'"))

        val mockgridDir = projectDir.resolve("mockgrid")
        assertTrue("Failed to create mockgrid directory", mockgridDir.mkdirs())
        mockgridDir.resolve("build.gradle.kts").writeText("// stub\n")

        val fullAfterAdd = runGradleProjects(projectDir, enableConfigurationCache = true)
        assertEquals("Expected run after adding mockgrid/ to succeed:\n${fullAfterAdd.output}", 0, fullAfterAdd.exitCode)
        assertTrue("Expected :mockgrid included after adding mockgrid/:\n${fullAfterAdd.output}", fullAfterAdd.output.contains("Project ':mockgrid'"))

        assertTrue("Failed to remove mockgrid directory", mockgridDir.deleteRecursively())

        val slimAfterRemove = runGradleProjects(projectDir, enableConfigurationCache = true)
        assertEquals("Expected run after removing mockgrid/ to succeed:\n${slimAfterRemove.output}", 0, slimAfterRemove.exitCode)
        assertFalse("Expected :mockgrid excluded after removing mockgrid/:\n${slimAfterRemove.output}", slimAfterRemove.output.contains("Project ':mockgrid'"))
    }

    private data class GradleResult(
        val exitCode: Int,
        val output: String,
    )

    private fun createProjectLayout(
        includeMockgridDir: Boolean,
        includeWorldDir: Boolean = false,
        includeViewerContractsDir: Boolean = includeWorldDir,
        includeViewerDataDir: Boolean = includeWorldDir,
        includeMediaAudioDir: Boolean = includeWorldDir,
        includeViewerHostDir: Boolean = includeWorldDir,
        includeAppDir: Boolean = false,
        includeWearDir: Boolean = false,
        includeMacrobenchmarkDir: Boolean = false,
        includeViewerContractsTestDir: Boolean = false,
        includeWorldTestDir: Boolean = false,
        includeViewerDataTestDir: Boolean = false,
        includeMediaAudioTestDir: Boolean = false,
        includeViewerHostTestDir: Boolean = false,
    ): File {
        val repoRoot = resolveRepoRoot()
        val projectDir = tempFolder.newFolder()
        val _ = repoRoot.resolve("settings.gradle.kts").copyTo(projectDir.resolve("settings.gradle.kts"))

        createStubModule(projectDir, "core")
        if (includeMockgridDir) {
            createStubModule(projectDir, "mockgrid")
        }
        if (includeViewerContractsDir) {
            createStubModule(projectDir, "viewer-contracts")
        }
        if (includeWorldDir) {
            createStubModule(projectDir, "world")
        }
        if (includeViewerDataDir) {
            createStubModule(projectDir, "viewer-data")
        }
        if (includeMediaAudioDir) {
            createStubModule(projectDir, "media-audio")
        }
        if (includeViewerHostDir) {
            createStubModule(projectDir, "viewer-host")
        }
        if (includeAppDir) {
            createStubModule(projectDir, "app")
        }
        if (includeWearDir) {
            createStubModule(projectDir, "wear")
        }
        if (includeMacrobenchmarkDir) {
            createStubModule(projectDir, "macrobenchmark")
        }
        if (includeViewerContractsTestDir) {
            val viewerContractsTestDir = projectDir.resolve("viewer-contracts/src/test")
            assertTrue("Failed to create viewer-contracts/src/test directory", viewerContractsTestDir.mkdirs())
        }
        if (includeWorldTestDir) {
            val worldTestDir = projectDir.resolve("world/src/test")
            assertTrue("Failed to create world/src/test directory", worldTestDir.mkdirs())
        }
        if (includeViewerDataTestDir) {
            val viewerDataTestDir = projectDir.resolve("viewer-data/src/test")
            assertTrue("Failed to create viewer-data/src/test directory", viewerDataTestDir.mkdirs())
        }
        if (includeMediaAudioTestDir) {
            val mediaAudioTestDir = projectDir.resolve("media-audio/src/test")
            assertTrue("Failed to create media-audio/src/test directory", mediaAudioTestDir.mkdirs())
        }
        if (includeViewerHostTestDir) {
            val viewerHostTestDir = projectDir.resolve("viewer-host/src/test")
            assertTrue("Failed to create viewer-host/src/test directory", viewerHostTestDir.mkdirs())
        }
        return projectDir
    }

    private fun createStubModule(
        projectDir: File,
        moduleName: String,
    ) {
        val moduleDir = projectDir.resolve(moduleName)
        assertTrue("Failed to create $moduleName directory", moduleDir.mkdirs())
        moduleDir.resolve("build.gradle.kts").writeText("// stub\n")
    }

    private fun runGradleProjects(
        projectDir: File,
        enableConfigurationCache: Boolean = false,
        jvmOnly: Boolean = true,
        importBuild: Boolean? = null,
    ): GradleResult {
        val repoRoot = resolveRepoRoot()
        val isWindows = System.getProperty("os.name").lowercase(Locale.ROOT).contains("win")
        val wrapper = repoRoot.resolve(if (isWindows) "gradlew.bat" else "gradlew")
        assertTrue("Gradle wrapper not found at ${wrapper.absolutePath}", wrapper.isFile)

        val command =
            mutableListOf(
                wrapper.absolutePath,
                "-p",
                projectDir.absolutePath,
                "projects",
                "--no-daemon",
                "--offline",
                "--no-build-cache",
                "-Dorg.gradle.jvmargs=-Xmx512m",
            )
        if (jvmOnly) {
            command.add("-Plinkpoint.jvmOnly=true")
        }
        if (importBuild != null) {
            command.add("-Plinkpoint.importBuild=$importBuild")
        }
        command.add(if (enableConfigurationCache) "--configuration-cache" else "--no-configuration-cache")

        val outputFile = File.createTempFile("gradle-projects-", ".log", tempFolder.root)
        val process =
            ProcessBuilder(command)
                .directory(projectDir)
                .redirectErrorStream(true)
                .redirectOutput(outputFile)
                .start()

        val finished = process.waitFor(120, TimeUnit.SECONDS)
        if (!finished) {
            val _ = process.destroyForcibly()
            val partial = if (outputFile.isFile) outputFile.readText(Charsets.UTF_8) else ""
            throw AssertionError("Gradle projects timed out after 120s.\nOutput:\n$partial")
        }
        return GradleResult(
            exitCode = process.exitValue(),
            output = outputFile.readText(Charsets.UTF_8),
        )
    }

    private fun resolveRepoRoot(): File {
        var dir: File? = File(".").canonicalFile
        while (dir != null) {
            if (dir.resolve("settings.gradle.kts").isFile && dir.resolve("gradlew").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Could not locate repository root containing settings.gradle.kts from ${File(".").absolutePath}")
    }
}
