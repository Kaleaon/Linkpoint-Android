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
 * `settings.gradle.kts`, `build-logic`, and module Gradle scripts.
 *
 * Runs the repository's Gradle wrapper against isolated temporary project directories containing
 * a copy of root `settings.gradle.kts` to verify:
 *  - slim checkouts without `mockgrid/` configure cleanly with `:core` only in JVM-only mode,
 *  - a regular file named `mockgrid`, `app/src/test`, `viewer-contracts/src/test`, `world/src/test`,
 *    `viewer-data/src/test`, `media-audio/src/test`, `viewer-host/src/test`,
 *    `viewer-theme/src/test`, `viewer-ui-state/src/test`, `viewer-host-ui/src/test`,
 *    `wear-contract/src/test`, or `core/src/test` does not trigger inclusion or a Gradle failure,
 *  - full checkouts include `:core`, `:mockgrid`, `:viewer-contracts`, `:world`, `:viewer-data`,
 *    `:media-audio`, `:viewer-host`, `:viewer-theme`, `:viewer-ui-state`, `:viewer-ui-components`,
 *    `:viewer-host-ui`, `:feature-build-studio`, `:feature-settings`, `:app`, `:wear`, and
 *    `:macrobenchmark`,
 *  - any of the local test-suite directories (`app/src/test`, `viewer-contracts/src/test`,
 *    `world/src/test`, `viewer-data/src/test`, `media-audio/src/test`, `viewer-host/src/test`,
 *    `viewer-theme/src/test`, `viewer-ui-state/src/test`, `viewer-host-ui/src/test`,
 *    `wear-contract/src/test`, or `core/src/test`) disables import mode even without `mockgrid/`,
 *  - `-Plinkpoint.importBuild=true` overrides local test suites and excludes `:mockgrid`, `:wear`,
 *    and `:macrobenchmark`,
 *  - Gradle configuration cache invalidates when `mockgrid/` is added or removed between runs, and
 *  - `settings.gradle.kts` and the shared `build-logic` helper share the exact same fifteen
 *    `hasLocalTestSuites` directory markers while `AndroidLibraryConventionPlugin` and all fifteen
 *    project `build.gradle.kts` scripts delegate to the shared helper without inline re-declarations.
 */
class SettingsGradleInclusionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun slimLayoutWithoutMockgridConfiguresCoreOnly() {
        val projectDir = createProjectLayout(includeMockgridDir = false)

        val result = runGradleProjects(projectDir)

        assertEquals("Expected Gradle projects to succeed on slim layout:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :wear-contract to be included:\n${result.output}", result.output.contains("Project ':wear-contract'"))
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
        assertTrue("Expected :wear-contract to be included:\n${result.output}", result.output.contains("Project ':wear-contract'"))
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :mockgrid to be included:\n${result.output}", result.output.contains("Project ':mockgrid'"))
        assertTrue("Expected :viewer-contracts to be included:\n${result.output}", result.output.contains("Project ':viewer-contracts'"))
        assertTrue("Expected :world to be included:\n${result.output}", result.output.contains("Project ':world'"))
        assertTrue("Expected :viewer-data to be included:\n${result.output}", result.output.contains("Project ':viewer-data'"))
        assertTrue("Expected :media-audio to be included:\n${result.output}", result.output.contains("Project ':media-audio'"))
        assertTrue("Expected :viewer-host to be included:\n${result.output}", result.output.contains("Project ':viewer-host'"))
        assertTrue("Expected :viewer-theme to be included:\n${result.output}", result.output.contains("Project ':viewer-theme'"))
        assertTrue("Expected :viewer-ui-state to be included:\n${result.output}", result.output.contains("Project ':viewer-ui-state'"))
        assertTrue("Expected :viewer-ui-components to be included:\n${result.output}", result.output.contains("Project ':viewer-ui-components'"))
        assertTrue("Expected :viewer-host-ui to be included:\n${result.output}", result.output.contains("Project ':viewer-host-ui'"))
        assertTrue("Expected :feature-build-studio to be included:\n${result.output}", result.output.contains("Project ':feature-build-studio'"))
        assertTrue("Expected :feature-settings to be included:\n${result.output}", result.output.contains("Project ':feature-settings'"))
        assertTrue("Expected :feature-inventory to be included:\n${result.output}", result.output.contains("Project ':feature-inventory'"))
        assertTrue("Expected :feature-social to be included:\n${result.output}", result.output.contains("Project ':feature-social'"))
        assertTrue("Expected :feature-world-tools to be included:\n${result.output}", result.output.contains("Project ':feature-world-tools'"))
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
    fun viewerThemeTestDirectoryDisablesImportModeInNonJvmLayout() {
        val projectDir =
            createProjectLayout(
                includeMockgridDir = false,
                includeWorldDir = true,
                includeAppDir = true,
                includeWearDir = true,
                includeMacrobenchmarkDir = true,
                includeViewerThemeTestDir = true,
            )

        val result = runGradleProjects(projectDir, jvmOnly = false)

        assertEquals("Expected Gradle projects to succeed when viewer-theme/src/test exists:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :world to be included:\n${result.output}", result.output.contains("Project ':world'"))
        assertTrue("Expected :viewer-theme to be included:\n${result.output}", result.output.contains("Project ':viewer-theme'"))
        assertTrue("Expected :app to be included:\n${result.output}", result.output.contains("Project ':app'"))
        assertTrue("Expected :wear to be included when viewer-theme/src/test disables import mode:\n${result.output}", result.output.contains("Project ':wear'"))
        assertTrue("Expected :macrobenchmark to be included when viewer-theme/src/test disables import mode:\n${result.output}", result.output.contains("Project ':macrobenchmark'"))
        assertFalse("Expected :mockgrid to be excluded when mockgrid/ is absent:\n${result.output}", result.output.contains("Project ':mockgrid'"))
    }

    @Test
    fun regularFileNamedViewerThemeTestDoesNotDisableImportMode() {
        val projectDir =
            createProjectLayout(
                includeMockgridDir = false,
                includeWorldDir = true,
                includeAppDir = true,
                includeWearDir = true,
                includeMacrobenchmarkDir = true,
            )
        val viewerThemeSrcDir = projectDir.resolve("viewer-theme/src")
        assertTrue("Failed to create viewer-theme/src directory", viewerThemeSrcDir.mkdirs())
        viewerThemeSrcDir.resolve("test").writeText("not a directory\n")

        val result = runGradleProjects(projectDir, jvmOnly = false)

        assertEquals("Expected Gradle projects to succeed when viewer-theme/src/test is a regular file:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :world to be included:\n${result.output}", result.output.contains("Project ':world'"))
        assertTrue("Expected :viewer-theme to be included:\n${result.output}", result.output.contains("Project ':viewer-theme'"))
        assertTrue("Expected :app to be included:\n${result.output}", result.output.contains("Project ':app'"))
        assertFalse("Expected :wear to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':wear'"))
        assertFalse("Expected :macrobenchmark to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':macrobenchmark'"))
        assertFalse("Expected :mockgrid to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':mockgrid'"))
    }

    @Test
    fun viewerUiStateTestDirectoryDisablesImportModeInNonJvmLayout() {
        val projectDir =
            createProjectLayout(
                includeMockgridDir = false,
                includeWorldDir = true,
                includeAppDir = true,
                includeWearDir = true,
                includeMacrobenchmarkDir = true,
                includeViewerUiStateTestDir = true,
            )

        val result = runGradleProjects(projectDir, jvmOnly = false)

        assertEquals("Expected Gradle projects to succeed when viewer-ui-state/src/test exists:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :world to be included:\n${result.output}", result.output.contains("Project ':world'"))
        assertTrue("Expected :viewer-ui-state to be included:\n${result.output}", result.output.contains("Project ':viewer-ui-state'"))
        assertTrue("Expected :viewer-ui-components to be included:\n${result.output}", result.output.contains("Project ':viewer-ui-components'"))
        assertTrue("Expected :viewer-host-ui to be included:\n${result.output}", result.output.contains("Project ':viewer-host-ui'"))
        assertTrue("Expected :feature-build-studio to be included:\n${result.output}", result.output.contains("Project ':feature-build-studio'"))
        assertTrue("Expected :feature-settings to be included:\n${result.output}", result.output.contains("Project ':feature-settings'"))
        assertTrue("Expected :feature-inventory to be included:\n${result.output}", result.output.contains("Project ':feature-inventory'"))
        assertTrue("Expected :feature-social to be included:\n${result.output}", result.output.contains("Project ':feature-social'"))
        assertTrue("Expected :feature-world-tools to be included:\n${result.output}", result.output.contains("Project ':feature-world-tools'"))
        assertTrue("Expected :app to be included:\n${result.output}", result.output.contains("Project ':app'"))
        assertTrue("Expected :wear to be included when viewer-ui-state/src/test disables import mode:\n${result.output}", result.output.contains("Project ':wear'"))
        assertTrue("Expected :macrobenchmark to be included when viewer-ui-state/src/test disables import mode:\n${result.output}", result.output.contains("Project ':macrobenchmark'"))
        assertFalse("Expected :mockgrid to be excluded when mockgrid/ is absent:\n${result.output}", result.output.contains("Project ':mockgrid'"))
    }

    @Test
    fun regularFileNamedViewerUiStateTestDoesNotDisableImportMode() {
        val projectDir =
            createProjectLayout(
                includeMockgridDir = false,
                includeWorldDir = true,
                includeAppDir = true,
                includeWearDir = true,
                includeMacrobenchmarkDir = true,
            )
        val viewerUiStateSrcDir = projectDir.resolve("viewer-ui-state/src")
        assertTrue("Failed to create viewer-ui-state/src directory", viewerUiStateSrcDir.mkdirs())
        viewerUiStateSrcDir.resolve("test").writeText("not a directory\n")

        val result = runGradleProjects(projectDir, jvmOnly = false)

        assertEquals("Expected Gradle projects to succeed when viewer-ui-state/src/test is a regular file:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :world to be included:\n${result.output}", result.output.contains("Project ':world'"))
        assertTrue("Expected :viewer-ui-state to be included:\n${result.output}", result.output.contains("Project ':viewer-ui-state'"))
        assertTrue("Expected :viewer-ui-components to be included:\n${result.output}", result.output.contains("Project ':viewer-ui-components'"))
        assertTrue("Expected :viewer-host-ui to be included:\n${result.output}", result.output.contains("Project ':viewer-host-ui'"))
        assertTrue("Expected :feature-build-studio to be included:\n${result.output}", result.output.contains("Project ':feature-build-studio'"))
        assertTrue("Expected :feature-settings to be included:\n${result.output}", result.output.contains("Project ':feature-settings'"))
        assertTrue("Expected :feature-inventory to be included:\n${result.output}", result.output.contains("Project ':feature-inventory'"))
        assertTrue("Expected :feature-social to be included:\n${result.output}", result.output.contains("Project ':feature-social'"))
        assertTrue("Expected :feature-world-tools to be included:\n${result.output}", result.output.contains("Project ':feature-world-tools'"))
        assertTrue("Expected :app to be included:\n${result.output}", result.output.contains("Project ':app'"))
        assertFalse("Expected :wear to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':wear'"))
        assertFalse("Expected :macrobenchmark to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':macrobenchmark'"))
        assertFalse("Expected :mockgrid to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':mockgrid'"))
    }

    @Test
    fun viewerHostUiTestDirectoryDisablesImportModeInNonJvmLayout() {
        val projectDir =
            createProjectLayout(
                includeMockgridDir = false,
                includeWorldDir = true,
                includeAppDir = true,
                includeWearDir = true,
                includeMacrobenchmarkDir = true,
                includeViewerHostUiTestDir = true,
            )

        val result = runGradleProjects(projectDir, jvmOnly = false)

        assertEquals("Expected Gradle projects to succeed when viewer-host-ui/src/test exists:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :world to be included:\n${result.output}", result.output.contains("Project ':world'"))
        assertTrue("Expected :viewer-ui-components to be included:\n${result.output}", result.output.contains("Project ':viewer-ui-components'"))
        assertTrue("Expected :viewer-host-ui to be included:\n${result.output}", result.output.contains("Project ':viewer-host-ui'"))
        assertTrue("Expected :app to be included:\n${result.output}", result.output.contains("Project ':app'"))
        assertTrue("Expected :wear to be included when viewer-host-ui/src/test disables import mode:\n${result.output}", result.output.contains("Project ':wear'"))
        assertTrue("Expected :macrobenchmark to be included when viewer-host-ui/src/test disables import mode:\n${result.output}", result.output.contains("Project ':macrobenchmark'"))
        assertFalse("Expected :mockgrid to be excluded when mockgrid/ is absent:\n${result.output}", result.output.contains("Project ':mockgrid'"))
    }

    @Test
    fun regularFileNamedViewerHostUiTestDoesNotDisableImportMode() {
        val projectDir =
            createProjectLayout(
                includeMockgridDir = false,
                includeWorldDir = true,
                includeAppDir = true,
                includeWearDir = true,
                includeMacrobenchmarkDir = true,
            )
        val viewerHostUiSrcDir = projectDir.resolve("viewer-host-ui/src")
        assertTrue("Failed to create viewer-host-ui/src directory", viewerHostUiSrcDir.mkdirs())
        viewerHostUiSrcDir.resolve("test").writeText("not a directory\n")

        val result = runGradleProjects(projectDir, jvmOnly = false)

        assertEquals("Expected Gradle projects to succeed when viewer-host-ui/src/test is a regular file:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :world to be included:\n${result.output}", result.output.contains("Project ':world'"))
        assertTrue("Expected :viewer-ui-components to be included:\n${result.output}", result.output.contains("Project ':viewer-ui-components'"))
        assertTrue("Expected :viewer-host-ui to be included:\n${result.output}", result.output.contains("Project ':viewer-host-ui'"))
        assertTrue("Expected :app to be included:\n${result.output}", result.output.contains("Project ':app'"))
        assertFalse("Expected :wear to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':wear'"))
        assertFalse("Expected :macrobenchmark to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':macrobenchmark'"))
        assertFalse("Expected :mockgrid to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':mockgrid'"))
    }

    @Test
    fun wearContractTestDirectoryDisablesImportModeInNonJvmLayout() {
        val projectDir =
            createProjectLayout(
                includeMockgridDir = false,
                includeWorldDir = true,
                includeAppDir = true,
                includeWearDir = true,
                includeMacrobenchmarkDir = true,
                includeWearContractTestDir = true,
            )

        val result = runGradleProjects(projectDir, jvmOnly = false)

        assertEquals("Expected Gradle projects to succeed when wear-contract/src/test exists:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :wear-contract to be included:\n${result.output}", result.output.contains("Project ':wear-contract'"))
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :world to be included:\n${result.output}", result.output.contains("Project ':world'"))
        assertTrue("Expected :app to be included:\n${result.output}", result.output.contains("Project ':app'"))
        assertTrue("Expected :wear to be included when wear-contract/src/test disables import mode:\n${result.output}", result.output.contains("Project ':wear'"))
        assertTrue("Expected :macrobenchmark to be included when wear-contract/src/test disables import mode:\n${result.output}", result.output.contains("Project ':macrobenchmark'"))
        assertFalse("Expected :mockgrid to be excluded when mockgrid/ is absent:\n${result.output}", result.output.contains("Project ':mockgrid'"))
    }

    @Test
    fun regularFileNamedWearContractTestDoesNotDisableImportMode() {
        val projectDir =
            createProjectLayout(
                includeMockgridDir = false,
                includeWorldDir = true,
                includeAppDir = true,
                includeWearDir = true,
                includeMacrobenchmarkDir = true,
            )
        val wearContractSrcDir = projectDir.resolve("wear-contract/src")
        assertTrue("Failed to create wear-contract/src directory", wearContractSrcDir.mkdirs())
        wearContractSrcDir.resolve("test").writeText("not a directory\n")

        val result = runGradleProjects(projectDir, jvmOnly = false)

        assertEquals("Expected Gradle projects to succeed when wear-contract/src/test is a regular file:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :wear-contract to be included:\n${result.output}", result.output.contains("Project ':wear-contract'"))
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :world to be included:\n${result.output}", result.output.contains("Project ':world'"))
        assertTrue("Expected :app to be included:\n${result.output}", result.output.contains("Project ':app'"))
        assertFalse("Expected :wear to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':wear'"))
        assertFalse("Expected :macrobenchmark to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':macrobenchmark'"))
        assertFalse("Expected :mockgrid to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':mockgrid'"))
    }

    @Test
    fun coreTestDirectoryDisablesImportModeInNonJvmLayout() {
        val projectDir =
            createProjectLayout(
                includeMockgridDir = false,
                includeWorldDir = true,
                includeAppDir = true,
                includeWearDir = true,
                includeMacrobenchmarkDir = true,
                includeCoreTestDir = true,
            )

        val result = runGradleProjects(projectDir, jvmOnly = false)

        assertEquals("Expected Gradle projects to succeed when core/src/test exists:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :world to be included:\n${result.output}", result.output.contains("Project ':world'"))
        assertTrue("Expected :app to be included:\n${result.output}", result.output.contains("Project ':app'"))
        assertTrue("Expected :wear to be included when core/src/test disables import mode:\n${result.output}", result.output.contains("Project ':wear'"))
        assertTrue("Expected :macrobenchmark to be included when core/src/test disables import mode:\n${result.output}", result.output.contains("Project ':macrobenchmark'"))
        assertFalse("Expected :mockgrid to be excluded when mockgrid/ is absent:\n${result.output}", result.output.contains("Project ':mockgrid'"))
    }

    @Test
    fun regularFileNamedCoreTestDoesNotDisableImportMode() {
        val projectDir =
            createProjectLayout(
                includeMockgridDir = false,
                includeWorldDir = true,
                includeAppDir = true,
                includeWearDir = true,
                includeMacrobenchmarkDir = true,
            )
        val coreSrcDir = projectDir.resolve("core/src")
        assertTrue("Failed to create core/src directory", coreSrcDir.mkdirs())
        coreSrcDir.resolve("test").writeText("not a directory\n")

        val result = runGradleProjects(projectDir, jvmOnly = false)

        assertEquals("Expected Gradle projects to succeed when core/src/test is a regular file:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :world to be included:\n${result.output}", result.output.contains("Project ':world'"))
        assertTrue("Expected :app to be included:\n${result.output}", result.output.contains("Project ':app'"))
        assertFalse("Expected :wear to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':wear'"))
        assertFalse("Expected :macrobenchmark to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':macrobenchmark'"))
        assertFalse("Expected :mockgrid to remain excluded in import mode:\n${result.output}", result.output.contains("Project ':mockgrid'"))
    }

    @Test
    fun appTestDirectoryDisablesImportModeInNonJvmLayout() {
        val projectDir =
            createProjectLayout(
                includeMockgridDir = false,
                includeWorldDir = true,
                includeAppDir = true,
                includeWearDir = true,
                includeMacrobenchmarkDir = true,
                includeAppTestDir = true,
            )

        val result = runGradleProjects(projectDir, jvmOnly = false)

        assertEquals("Expected Gradle projects to succeed when app/src/test exists:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :world to be included:\n${result.output}", result.output.contains("Project ':world'"))
        assertTrue("Expected :app to be included:\n${result.output}", result.output.contains("Project ':app'"))
        assertTrue("Expected :wear to be included when app/src/test disables import mode:\n${result.output}", result.output.contains("Project ':wear'"))
        assertTrue("Expected :macrobenchmark to be included when app/src/test disables import mode:\n${result.output}", result.output.contains("Project ':macrobenchmark'"))
        assertFalse("Expected :mockgrid to be excluded when mockgrid/ is absent:\n${result.output}", result.output.contains("Project ':mockgrid'"))
    }

    @Test
    fun regularFileNamedAppTestDoesNotDisableImportMode() {
        val projectDir =
            createProjectLayout(
                includeMockgridDir = false,
                includeWorldDir = true,
                includeAppDir = true,
                includeWearDir = true,
                includeMacrobenchmarkDir = true,
            )
        val appSrcDir = projectDir.resolve("app/src")
        assertTrue("Failed to create app/src directory", appSrcDir.mkdirs())
        appSrcDir.resolve("test").writeText("not a directory\n")

        val result = runGradleProjects(projectDir, jvmOnly = false)

        assertEquals("Expected Gradle projects to succeed when app/src/test is a regular file:\n${result.output}", 0, result.exitCode)
        assertTrue("Expected :core to be included:\n${result.output}", result.output.contains("Project ':core'"))
        assertTrue("Expected :world to be included:\n${result.output}", result.output.contains("Project ':world'"))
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
    fun allProjectScriptsDelegateToSharedBuildLogicImportBuildHelper() {
        val repoRoot = resolveRepoRoot()
        val settingsMarkers = extractSettingsGradleMarkers(repoRoot)
        val expectedMarkers =
            listOf(
                "app/src/test",
                "viewer-contracts/src/test",
                "world/src/test",
                "viewer-data/src/test",
                "media-audio/src/test",
                "viewer-host/src/test",
                "viewer-theme/src/test",
                "viewer-ui-state/src/test",
                "viewer-ui-components/src/test",
                "viewer-host-ui/src/test",
                "feature-build-studio/src/test",
                "feature-settings/src/test",
                "feature-inventory/src/test",
                "feature-social/src/test",
                "feature-world-tools/src/test",
                "wear-contract/src/test",
                "core/src/test",
                "mockgrid",
            )
        assertEquals(
            "Expected settings.gradle.kts hasLocalTestSuites to check all fifteen canonical markers",
            expectedMarkers,
            settingsMarkers,
        )

        val projectScripts =
            listOf(
                "build.gradle.kts",
                "wear-contract/build.gradle.kts",
                "core/build.gradle.kts",
                "viewer-contracts/build.gradle.kts",
                "world/build.gradle.kts",
                "viewer-data/build.gradle.kts",
                "media-audio/build.gradle.kts",
                "viewer-host/build.gradle.kts",
                "viewer-host-ui/build.gradle.kts",
                "viewer-theme/build.gradle.kts",
                "viewer-ui-state/build.gradle.kts",
                "viewer-ui-components/build.gradle.kts",
                "viewer-host-ui/build.gradle.kts",
                "feature-build-studio/build.gradle.kts",
                "feature-settings/build.gradle.kts",
                "feature-inventory/build.gradle.kts",
                "feature-social/build.gradle.kts",
                "feature-world-tools/build.gradle.kts",
                "app/build.gradle.kts",
            )

        for (relativePath in projectScripts) {
            val scriptFile = repoRoot.resolve(relativePath)
            assertTrue("Expected Gradle script at $relativePath", scriptFile.isFile)
            val content = scriptFile.readText(Charsets.UTF_8)
            assertTrue(
                "Expected $relativePath to import app.linkpoint.buildlogic.isImportBuild",
                content.contains("import app.linkpoint.buildlogic.isImportBuild"),
            )
            assertTrue(
                "Expected $relativePath to assign val isImportBuild = isImportBuild(project)",
                content.contains("val isImportBuild = isImportBuild(project)"),
            )
            assertFalse(
                "Expected $relativePath not to declare an inline hasLocalTestSuites guard",
                content.contains("hasLocalTestSuites"),
            )
        }
        val buildLogicScriptFile = repoRoot.resolve("build-logic/build.gradle.kts")
        assertTrue("Expected Gradle script at build-logic/build.gradle.kts", buildLogicScriptFile.isFile)
        val buildLogicMarkers = extractBuildLogicGradleMarkers(repoRoot)
        assertEquals(
            "Expected build-logic/build.gradle.kts hasLocalTestSuites to check all fifteen canonical markers",
            expectedMarkers,
            buildLogicMarkers,
        )
        val buildLogicContent = buildLogicScriptFile.readText(Charsets.UTF_8)
        assertTrue(
            "Expected build-logic/build.gradle.kts to define hasUnitTestSources guarded by !isImportBuild and src/test",
            Regex(
                """val\s+hasUnitTestSources\s*=\s*!isImportBuild\s*&&\s*layout\.projectDirectory\.dir\("src/test"\)\.asFile\.isDirectory""",
            ).containsMatchIn(buildLogicContent),
        )
        val guardedDepsMatch =
            requireNotNull(
                Regex("""if\s*\(\s*hasUnitTestSources\s*\)\s*\{([^}]*)\}""")
                    .find(buildLogicContent),
            ) {
                "Expected build-logic/build.gradle.kts to guard testImplementation dependencies behind if (hasUnitTestSources)"
            }
        val guardedDepsBody = guardedDepsMatch.groupValues[1]
        assertTrue(
            "Expected testImplementation(libs.junit) inside if (hasUnitTestSources) in build-logic/build.gradle.kts",
            guardedDepsBody.contains("testImplementation(libs.junit)"),
        )
        assertTrue(
            "Expected testImplementation(gradleTestKit()) inside if (hasUnitTestSources) in build-logic/build.gradle.kts",
            guardedDepsBody.contains("testImplementation(gradleTestKit())"),
        )
        val unguardedContent = buildLogicContent.replaceRange(guardedDepsMatch.range, "")
        assertFalse(
            "Expected build-logic/build.gradle.kts not to declare unguarded testImplementation(libs.junit)",
            unguardedContent.contains("testImplementation(libs.junit)"),
        )
        assertFalse(
            "Expected build-logic/build.gradle.kts not to declare unguarded testImplementation(gradleTestKit())",
            unguardedContent.contains("testImplementation(gradleTestKit())"),
        )
        assertTrue(
            "Expected build-logic/build.gradle.kts to gate tasks.test on hasUnitTestSources",
            Regex("""tasks\.test\s*\{\s*enabled\s*=\s*hasUnitTestSources\s*\}""")
                .containsMatchIn(buildLogicContent),
        )
    }

    @Test
    fun allAndroidLibraryModulesApplySharedConventionPlugin() {
        val repoRoot = resolveRepoRoot()
        val discoveredAndroidLibraryScripts =
            repoRoot
                .listFiles()
                .orEmpty()
                .filter { it.isDirectory && it.name != "build-logic" }
                .map { it.resolve("build.gradle.kts") }
                .filter { it.isFile && it.readText(Charsets.UTF_8).contains("alias(libs.plugins.android.library)") }
                .map { "${it.parentFile.name}/build.gradle.kts" }
                .sorted()

        val expectedAndroidLibraryScripts =
            listOf(
                "feature-build-studio/build.gradle.kts",
                "feature-settings/build.gradle.kts",
                "feature-inventory/build.gradle.kts",
                "feature-social/build.gradle.kts",
                "feature-world-tools/build.gradle.kts",
                "media-audio/build.gradle.kts",
                "viewer-contracts/build.gradle.kts",
                "viewer-data/build.gradle.kts",
                "viewer-host/build.gradle.kts",
                "viewer-host-ui/build.gradle.kts",
                "viewer-theme/build.gradle.kts",
                "viewer-ui-components/build.gradle.kts",
                "viewer-ui-state/build.gradle.kts",
                "world/build.gradle.kts",
            )

        for (expectedPath in expectedAndroidLibraryScripts) {
            assertTrue(
                "Expected $expectedPath to be discovered as an Android library module (discovered: $discoveredAndroidLibraryScripts)",
                discoveredAndroidLibraryScripts.contains(expectedPath),
            )
        }

        for (relativePath in discoveredAndroidLibraryScripts) {
            val scriptFile = repoRoot.resolve(relativePath)
            assertTrue("Expected Gradle script at $relativePath", scriptFile.isFile)
            val content = scriptFile.readText(Charsets.UTF_8)
            val appliesSharedConvention =
                content.contains("id(\"linkpoint.android-library\")") ||
                    content.contains("id(\"linkpoint.android-compose-library\")")
            assertTrue(
                "Expected $relativePath to apply id(\"linkpoint.android-library\") or id(\"linkpoint.android-compose-library\")",
                appliesSharedConvention,
            )
        }
    }

    @Test
    fun buildLogicHelperMatchesSettingsMarkersAndAndroidLibraryPluginDelegates() {
        val repoRoot = resolveRepoRoot()
        val settingsMarkers = extractSettingsGradleMarkers(repoRoot)
        val buildLogicPath = repoRoot.resolve("build-logic").absolutePath.replace("\\", "/")

        val projectDir = tempFolder.newFolder()
        projectDir.resolve("settings.gradle.kts").writeText(
            """
            pluginManagement {
                includeBuild("$buildLogicPath")
                repositories {
                    maven { url = java.net.URI("https://maven-central.storage-download.googleapis.com/maven2/") }
                    google()
                    mavenCentral()
                    gradlePluginPortal()
                }
            }
            rootProject.name = "build-logic-import-guard-probe"
            """.trimIndent() + "\n",
        )
        projectDir.resolve("build.gradle.kts").writeText(
            """
            import app.linkpoint.buildlogic.AndroidLibraryConventionPlugin
            import app.linkpoint.buildlogic.LOCAL_TEST_SUITE_MARKER_PATHS
            import app.linkpoint.buildlogic.hasLocalTestSuites
            import app.linkpoint.buildlogic.isImportBuild

            plugins {
                id("linkpoint.build-logic")
            }

            tasks.register("verifyBuildLogicImportBuildGuard") {
                val markers = LOCAL_TEST_SUITE_MARKER_PATHS
                val localSuites = hasLocalTestSuites(project)
                val importBuild = isImportBuild(project)
                doLast {
                    val pluginBytes =
                        requireNotNull(
                            AndroidLibraryConventionPlugin::class.java
                                .getResourceAsStream("AndroidLibraryConventionPlugin.class"),
                        ) { "Missing AndroidLibraryConventionPlugin bytecode resource" }
                            .use { it.readBytes() }
                    val pluginBytecodeText = String(pluginBytes, Charsets.ISO_8859_1)
                    val callsSharedHelper =
                        pluginBytecodeText.contains("app/linkpoint/buildlogic/ImportBuildHelpersKt") &&
                            pluginBytecodeText.contains("isImportBuild")
                    val inlinesHasLocalTestSuites = pluginBytecodeText.contains("hasLocalTestSuites")
                    val inlinedMarkers = markers.filter { pluginBytecodeText.contains(it) }

                    println("BUILD_LOGIC_MARKERS=${'$'}{markers.joinToString(",")}")
                    println("HAS_LOCAL_TEST_SUITES=${'$'}localSuites")
                    println("IS_IMPORT_BUILD=${'$'}importBuild")
                    println("PLUGIN_CALLS_HELPER=${'$'}callsSharedHelper")
                    println("PLUGIN_INLINES_HAS_LOCAL_TEST_SUITES=${'$'}inlinesHasLocalTestSuites")
                    println("PLUGIN_INLINED_MARKERS=${'$'}{inlinedMarkers.joinToString(",")}")
                }
            }
            """.trimIndent() + "\n",
        )

        val slimResult =
            runGradleTask(
                projectDir = projectDir,
                taskName = "verifyBuildLogicImportBuildGuard",
                jvmOnly = true,
            )
        assertEquals(
            "Expected build-logic probe task to succeed on slim layout:\n${slimResult.output}",
            0,
            slimResult.exitCode,
        )
        val buildLogicMarkers =
            extractOutputValue(slimResult.output, "BUILD_LOGIC_MARKERS")
                .split(',')
                .filter { it.isNotEmpty() }
        assertEquals(
            "Expected build-logic LOCAL_TEST_SUITE_MARKER_PATHS to match settings.gradle.kts markers",
            settingsMarkers,
            buildLogicMarkers,
        )
        assertEquals(
            "Expected hasLocalTestSuites(project) == false on slim layout:\n${slimResult.output}",
            "false",
            extractOutputValue(slimResult.output, "HAS_LOCAL_TEST_SUITES"),
        )
        assertEquals(
            "Expected isImportBuild(project) == true on slim layout:\n${slimResult.output}",
            "true",
            extractOutputValue(slimResult.output, "IS_IMPORT_BUILD"),
        )
        assertEquals(
            "Expected AndroidLibraryConventionPlugin to call shared ImportBuildHelpersKt.isImportBuild:\n${slimResult.output}",
            "true",
            extractOutputValue(slimResult.output, "PLUGIN_CALLS_HELPER"),
        )
        assertEquals(
            "Expected AndroidLibraryConventionPlugin not to inline hasLocalTestSuites:\n${slimResult.output}",
            "false",
            extractOutputValue(slimResult.output, "PLUGIN_INLINES_HAS_LOCAL_TEST_SUITES"),
        )
        assertEquals(
            "Expected AndroidLibraryConventionPlugin not to inline any marker paths:\n${slimResult.output}",
            "",
            extractOutputValue(slimResult.output, "PLUGIN_INLINED_MARKERS"),
        )

        val coreTestDir = projectDir.resolve("core/src/test")
        assertTrue("Failed to create core/src/test directory", coreTestDir.mkdirs())

        val withCoreTestResult =
            runGradleTask(
                projectDir = projectDir,
                taskName = "verifyBuildLogicImportBuildGuard",
                jvmOnly = true,
            )
        assertEquals(
            "Expected build-logic probe task to succeed when core/src/test exists:\n${withCoreTestResult.output}",
            0,
            withCoreTestResult.exitCode,
        )
        assertEquals(
            "Expected hasLocalTestSuites(project) == true when core/src/test exists:\n${withCoreTestResult.output}",
            "true",
            extractOutputValue(withCoreTestResult.output, "HAS_LOCAL_TEST_SUITES"),
        )
        assertEquals(
            "Expected isImportBuild(project) == false when core/src/test exists:\n${withCoreTestResult.output}",
            "false",
            extractOutputValue(withCoreTestResult.output, "IS_IMPORT_BUILD"),
        )

        val explicitOverrideResult =
            runGradleTask(
                projectDir = projectDir,
                taskName = "verifyBuildLogicImportBuildGuard",
                jvmOnly = true,
                importBuild = true,
            )
        assertEquals(
            "Expected build-logic probe task to succeed with -Plinkpoint.importBuild=true:\n${explicitOverrideResult.output}",
            0,
            explicitOverrideResult.exitCode,
        )
        assertEquals(
            "Expected isImportBuild(project) == true when -Plinkpoint.importBuild=true overrides local test suites:\n${explicitOverrideResult.output}",
            "true",
            extractOutputValue(explicitOverrideResult.output, "IS_IMPORT_BUILD"),
        )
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
        includeViewerThemeDir: Boolean = includeWorldDir,
        includeViewerUiStateDir: Boolean = includeWorldDir,
        includeViewerUiComponentsDir: Boolean = includeWorldDir,
        includeViewerHostUiDir: Boolean = includeWorldDir,
        includeFeatureBuildStudioDir: Boolean = includeWorldDir,
        includeFeatureSettingsDir: Boolean = includeWorldDir,
        includeAppDir: Boolean = false,
        includeWearDir: Boolean = false,
        includeMacrobenchmarkDir: Boolean = false,
        includeViewerContractsTestDir: Boolean = false,
        includeWorldTestDir: Boolean = false,
        includeViewerDataTestDir: Boolean = false,
        includeMediaAudioTestDir: Boolean = false,
        includeViewerHostTestDir: Boolean = false,
        includeViewerThemeTestDir: Boolean = false,
        includeViewerUiStateTestDir: Boolean = false,
        includeViewerHostUiTestDir: Boolean = false,
        includeWearContractTestDir: Boolean = false,
        includeCoreTestDir: Boolean = false,
        includeAppTestDir: Boolean = false,
    ): File {
        val repoRoot = resolveRepoRoot()
        val projectDir = tempFolder.newFolder()
        val _ = repoRoot.resolve("settings.gradle.kts").copyTo(projectDir.resolve("settings.gradle.kts"))

        createStubModule(projectDir, "wear-contract")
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
        if (includeViewerThemeDir) {
            createStubModule(projectDir, "viewer-theme")
        }
        if (includeViewerUiStateDir) {
            createStubModule(projectDir, "viewer-ui-state")
        }
        if (includeViewerUiComponentsDir) {
            createStubModule(projectDir, "viewer-ui-components")
        }
        if (includeViewerHostUiDir) {
            createStubModule(projectDir, "viewer-host-ui")
        }
        if (includeFeatureBuildStudioDir) {
            createStubModule(projectDir, "feature-build-studio")
        }
        if (includeFeatureSettingsDir) {
            createStubModule(projectDir, "feature-settings")
            createStubModule(projectDir, "feature-inventory")
            createStubModule(projectDir, "feature-social")
            createStubModule(projectDir, "feature-world-tools")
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
        if (includeViewerThemeTestDir) {
            val viewerThemeTestDir = projectDir.resolve("viewer-theme/src/test")
            assertTrue("Failed to create viewer-theme/src/test directory", viewerThemeTestDir.mkdirs())
        }
        if (includeViewerUiStateTestDir) {
            val viewerUiStateTestDir = projectDir.resolve("viewer-ui-state/src/test")
            assertTrue("Failed to create viewer-ui-state/src/test directory", viewerUiStateTestDir.mkdirs())
        }
        if (includeViewerHostUiTestDir) {
            val viewerHostUiTestDir = projectDir.resolve("viewer-host-ui/src/test")
            assertTrue("Failed to create viewer-host-ui/src/test directory", viewerHostUiTestDir.mkdirs())
        }
        if (includeWearContractTestDir) {
            val wearContractTestDir = projectDir.resolve("wear-contract/src/test")
            assertTrue("Failed to create wear-contract/src/test directory", wearContractTestDir.mkdirs())
        }
        if (includeCoreTestDir) {
            val coreTestDir = projectDir.resolve("core/src/test")
            assertTrue("Failed to create core/src/test directory", coreTestDir.mkdirs())
        }
        if (includeAppTestDir) {
            val appTestDir = projectDir.resolve("app/src/test")
            assertTrue("Failed to create app/src/test directory", appTestDir.mkdirs())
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

    private fun extractSettingsGradleMarkers(repoRoot: File): List<String> {
        val settingsFile = repoRoot.resolve("settings.gradle.kts")
        assertTrue("Expected settings.gradle.kts at ${settingsFile.absolutePath}", settingsFile.isFile)
        val content = settingsFile.readText(Charsets.UTF_8)
        val startIndex = content.indexOf("val hasLocalTestSuites =")
        assertTrue("Expected hasLocalTestSuites definition in settings.gradle.kts", startIndex >= 0)
        val endIndex = content.indexOf("val isImportBuild =", startIndex)
        assertTrue("Expected isImportBuild definition after hasLocalTestSuites in settings.gradle.kts", endIndex > startIndex)
        val guardBlock = content.substring(startIndex, endIndex)
        return Regex("""file\("([^"]+)"\)\.isDirectory""")
            .findAll(guardBlock)
            .map { it.groupValues[1] }
            .toList()
    }

    private fun extractBuildLogicGradleMarkers(repoRoot: File): List<String> {
        val buildLogicFile = repoRoot.resolve("build-logic/build.gradle.kts")
        assertTrue("Expected build-logic/build.gradle.kts at ${buildLogicFile.absolutePath}", buildLogicFile.isFile)
        val content = buildLogicFile.readText(Charsets.UTF_8)
        val startIndex = content.indexOf("val hasLocalTestSuites =")
        assertTrue("Expected hasLocalTestSuites definition in build-logic/build.gradle.kts", startIndex >= 0)
        val endIndex = content.indexOf("val isImportBuild =", startIndex)
        assertTrue("Expected isImportBuild definition after hasLocalTestSuites in build-logic/build.gradle.kts", endIndex > startIndex)
        val guardBlock = content.substring(startIndex, endIndex)
        return Regex(""""([^"]+)"""")
            .findAll(guardBlock)
            .map { it.groupValues[1] }
            .toList()
    }

    private fun extractOutputValue(
        output: String,
        key: String,
    ): String {
        val prefix = "$key="
        val line =
            output
                .lineSequence()
                .firstOrNull { it.startsWith(prefix) }
                ?: throw AssertionError("Expected output line starting with '$prefix' in:\n$output")
        return line.removePrefix(prefix)
    }

    private fun runGradleProjects(
        projectDir: File,
        enableConfigurationCache: Boolean = false,
        jvmOnly: Boolean = true,
        importBuild: Boolean? = null,
    ): GradleResult = runGradleTask(
        projectDir = projectDir,
        taskName = "projects",
        enableConfigurationCache = enableConfigurationCache,
        jvmOnly = jvmOnly,
        importBuild = importBuild,
    )

    @Test
    fun buildLogicTestShardingPartitionsClassesAndPreservesConfigurationCache() {
        val repoRoot = resolveRepoRoot()
        val buildLogicPath = repoRoot.resolve("build-logic").absolutePath.replace("\\", "/")

        val projectDir = tempFolder.newFolder()
        projectDir.resolve("settings.gradle.kts").writeText(
            """
            pluginManagement {
                includeBuild("$buildLogicPath")
                repositories {
                    maven { url = java.net.URI("https://maven-central.storage-download.googleapis.com/maven2/") }
                    google()
                    mavenCentral()
                    gradlePluginPortal()
                }
            }
            rootProject.name = "build-logic-test-sharding-probe"
            """.trimIndent() + "\n",
        )
        projectDir.resolve("build.gradle.kts").writeText(
            """
            import app.linkpoint.buildlogic.configureRoborazziOnlyFiltering
            import app.linkpoint.buildlogic.configureTestSharding
            import app.linkpoint.buildlogic.resolveConfiguredRoborazziOnly
            import app.linkpoint.buildlogic.resolveConfiguredTestShard
            import app.linkpoint.buildlogic.testShardForClass
            import org.gradle.api.tasks.testing.Test as GradleTestTask

            plugins {
                id("linkpoint.build-logic")
            }

            val shard = resolveConfiguredTestShard(providers)
            val roborazziOnly = resolveConfiguredRoborazziOnly(providers)

            tasks.register<GradleTestTask>("probeShardedTest") {
                configureRoborazziOnlyFiltering(this, roborazziOnly)
                configureTestSharding(this, shard)
            }

            tasks.register("verifyShardingPartition") {
                val shardLabel = shard?.let { "${'$'}{it.index}/${'$'}{it.count}" } ?: "all"
                val roboLabel = roborazziOnly.toString()
                doLast {
                    val sampleClasses = (1..300).map { idx ->
                        "app/linkpoint/viewer/ui/Sample${'$'}idx" + "Test.class"
                    }
                    for (count in listOf(1, 2, 3, 4)) {
                        val buckets = Array(count) { mutableListOf<String>() }
                        for (cls in sampleClasses) {
                            buckets[testShardForClass(cls, count)].add(cls)
                        }
                        val union = buckets.flatMap { it }.sorted()
                        require(union == sampleClasses.sorted()) {
                            "Shard union mismatch for count=${'$'}count"
                        }
                    }
                    println("SHARD_CONFIG=${'$'}shardLabel")
                    println("ROBORAZZI_ONLY=${'$'}roboLabel")
                }
            }
            """.trimIndent() + "\n",
        )

        val firstRun =
            runGradleTask(
                projectDir = projectDir,
                taskName = "verifyShardingPartition",
                enableConfigurationCache = true,
                jvmOnly = true,
                extraArgs = listOf("-Plinkpoint.testShardIndex=1", "-Plinkpoint.testShardCount=3"),
            )
        assertEquals("Expected first sharding probe run to succeed:\n${firstRun.output}", 0, firstRun.exitCode)
        assertEquals("1/3", extractOutputValue(firstRun.output, "SHARD_CONFIG"))
        assertEquals("false", extractOutputValue(firstRun.output, "ROBORAZZI_ONLY"))

        val secondRun =
            runGradleTask(
                projectDir = projectDir,
                taskName = "verifyShardingPartition",
                enableConfigurationCache = true,
                jvmOnly = true,
                extraArgs = listOf("-Plinkpoint.testShardIndex=1", "-Plinkpoint.testShardCount=3"),
            )
        assertEquals("Expected second sharding probe run to succeed:\n${secondRun.output}", 0, secondRun.exitCode)
        assertTrue(
            "Expected configuration cache reuse on second sharded run:\n${secondRun.output}",
            secondRun.output.contains("Reusing configuration cache."),
        )

        val roborazziRun =
            runGradleTask(
                projectDir = projectDir,
                taskName = "verifyShardingPartition",
                enableConfigurationCache = true,
                jvmOnly = true,
                extraArgs = listOf("-Plinkpoint.roborazziOnly=true"),
            )
        assertEquals("Expected roborazziOnly probe run to succeed:\n${roborazziRun.output}", 0, roborazziRun.exitCode)
        assertEquals("all", extractOutputValue(roborazziRun.output, "SHARD_CONFIG"))
        assertEquals("true", extractOutputValue(roborazziRun.output, "ROBORAZZI_ONLY"))
    }

    @Test
    fun skipNativeBuildGuardAllowsWearTasksAndBlocksAppAndUnqualifiedPackagingTasks() {
        val repoRoot = resolveRepoRoot()
        val appBuildScript = repoRoot.resolve("app/build.gradle.kts").readText(Charsets.UTF_8)
        val skipDeclStart = appBuildScript.indexOf("val skipNativeBuild =")
        val androidBlockStart = appBuildScript.indexOf("\nandroid {", startIndex = skipDeclStart)
        assertTrue(
            "Expected val skipNativeBuild and android { block in app/build.gradle.kts",
            skipDeclStart >= 0 && androidBlockStart > skipDeclStart,
        )
        val guardSnippet = appBuildScript.substring(skipDeclStart, androidBlockStart).trim()

        val projectDir = tempFolder.newFolder("skip-native-build-guard")
        projectDir.resolve("settings.gradle.kts").writeText(
            """
            rootProject.name = "skip-native-build-guard-test"
            include(":app", ":wear")
            """.trimIndent() + "\n",
        )
        val appDir = projectDir.resolve("app").also { assertTrue(it.mkdirs()) }
        appDir.resolve("build.gradle.kts").writeText(
            guardSnippet + "\n\n" +
                """
                tasks.register("assembleRelease")
                tasks.register("assembleDebug")
                tasks.register("bundleDebug")
                tasks.register("bundleRelease")
                tasks.register("bundleDebugAar")
                tasks.register("bundleDebugClassesToCompileJar")
                tasks.register("bundleDebugClassesToRuntimeJar")
                tasks.register("benchmarkNativeJ2k")
                tasks.register("benchmarkNativeTexcomp")
                tasks.register("benchmarkNativeVorbis")
                """.trimIndent() + "\n",
        )
        val wearDir = projectDir.resolve("wear").also { assertTrue(it.mkdirs()) }
        wearDir.resolve("build.gradle.kts").writeText(
            """
            tasks.register("assembleRelease")
            tasks.register("testDebugUnitTest")
            tasks.register("lintDebug")
            """.trimIndent() + "\n",
        )

        val allowedTasks =
            listOf(
                ":wear:assembleRelease",
                ":wear:testDebugUnitTest",
                ":wear:lintDebug",
                ":app:bundleDebugClassesToCompileJar",
                ":app:bundleDebugClassesToRuntimeJar",
                ":app:benchmarkNativeJ2k",
                ":app:benchmarkNativeTexcomp",
                ":app:benchmarkNativeVorbis",
            )
        val allowedResult =
            runGradleTask(
                projectDir = projectDir,
                taskName = allowedTasks.first(),
                enableConfigurationCache = true,
                jvmOnly = false,
                extraArgs =
                allowedTasks.drop(1) +
                    listOf(
                        "-Plinkpoint.skipNativeBuild=true",
                        "-Dorg.gradle.unsafe.isolated-projects=true",
                    ),
            )
        assertEquals(
            "Expected ${allowedTasks.joinToString(" ")} to succeed with -Plinkpoint.skipNativeBuild=true:\n${allowedResult.output}",
            0,
            allowedResult.exitCode,
        )

        for (blockedTask in listOf(
            ":app:assembleRelease",
            ":app:assembleDebug",
            ":app:bundleDebug",
            ":app:bundleRelease",
            ":app:bundleDebugAar",
            "app:assembleRelease",
            "assembleRelease",
        )) {
            val expectedTaskPath =
                if (blockedTask.startsWith(":app:")) {
                    blockedTask
                } else {
                    ":app:${blockedTask.substringAfterLast(':')}"
                }
            val result =
                runGradleTask(
                    projectDir = projectDir,
                    taskName = blockedTask,
                    enableConfigurationCache = true,
                    jvmOnly = false,
                    extraArgs =
                    listOf(
                        "-Plinkpoint.skipNativeBuild=true",
                        "-Dorg.gradle.unsafe.isolated-projects=true",
                    ),
                )
            assertTrue(
                "Expected $blockedTask to fail with -Plinkpoint.skipNativeBuild=true:\n${result.output}",
                result.exitCode != 0,
            )
            assertTrue(
                "Expected skipNativeBuild guard error message for $blockedTask:\n${result.output}",
                result.output.contains("linkpoint.skipNativeBuild=true cannot be used with packaging, JNI, or device-test task(s): $expectedTaskPath"),
            )
        }
    }

    @Test
    fun skipFilamentMaterialsGuardAllowsTestAndBenchmarkTasksAndBlocksPackagingAndDeviceTests() {
        val repoRoot = resolveRepoRoot()
        val appBuildScript = repoRoot.resolve("app/build.gradle.kts").readText(Charsets.UTF_8)
        val skipDeclStart = appBuildScript.indexOf("val skipFilamentMaterials =")
        val androidBlockStart = appBuildScript.indexOf("\nandroid {", startIndex = skipDeclStart)
        assertTrue(
            "Expected val skipFilamentMaterials and android { block in app/build.gradle.kts",
            skipDeclStart >= 0 && androidBlockStart > skipDeclStart,
        )
        val guardSnippet = appBuildScript.substring(skipDeclStart, androidBlockStart).trim()

        val projectDir = tempFolder.newFolder("skip-filament-materials-guard")
        projectDir.resolve("settings.gradle.kts").writeText(
            """
            rootProject.name = "skip-filament-materials-guard-test"
            include(":app", ":wear")
            """.trimIndent() + "\n",
        )
        val appDir = projectDir.resolve("app").also { assertTrue(it.mkdirs()) }
        appDir.resolve("build.gradle.kts").writeText(
            guardSnippet + "\n\n" +
                """
                tasks.register("assembleRelease")
                tasks.register("assembleDebug")
                tasks.register("bundleDebug")
                tasks.register("bundleRelease")
                tasks.register("packageDebug")
                tasks.register("packageRelease")
                tasks.register("connectedDebugAndroidTest")
                tasks.register("pixel6Api34AtdDebugAndroidTest")
                tasks.register("bundleDebugClassesToCompileJar")
                tasks.register("bundleDebugClassesToRuntimeJar")
                tasks.register("packageDebugResources")
                tasks.register("packageDebugUnitTestForUnitTest")
                tasks.register("verifyRoborazziDebug")
                tasks.register("benchmarkTest")
                """.trimIndent() + "\n",
        )
        val wearDir = projectDir.resolve("wear").also { assertTrue(it.mkdirs()) }
        wearDir.resolve("build.gradle.kts").writeText(
            """
            tasks.register("assembleRelease")
            """.trimIndent() + "\n",
        )

        val allowedTasks =
            listOf(
                ":wear:assembleRelease",
                ":app:bundleDebugClassesToCompileJar",
                ":app:bundleDebugClassesToRuntimeJar",
                ":app:packageDebugResources",
                ":app:packageDebugUnitTestForUnitTest",
                ":app:verifyRoborazziDebug",
                ":app:benchmarkTest",
            )
        val allowedResult =
            runGradleTask(
                projectDir = projectDir,
                taskName = allowedTasks.first(),
                enableConfigurationCache = true,
                jvmOnly = false,
                extraArgs =
                allowedTasks.drop(1) +
                    listOf(
                        "-Plinkpoint.skipFilamentMaterials=true",
                        "-Dorg.gradle.unsafe.isolated-projects=true",
                    ),
            )
        assertEquals(
            "Expected ${allowedTasks.joinToString(" ")} to succeed with -Plinkpoint.skipFilamentMaterials=true:\n${allowedResult.output}",
            0,
            allowedResult.exitCode,
        )

        for (blockedTask in listOf(
            ":app:assembleDebug",
            ":app:assembleRelease",
            ":app:bundleRelease",
            ":app:packageDebug",
            ":app:connectedDebugAndroidTest",
            ":app:pixel6Api34AtdDebugAndroidTest",
        )) {
            val expectedTaskPath =
                if (blockedTask.startsWith(":app:")) {
                    blockedTask
                } else {
                    ":app:${blockedTask.substringAfterLast(':')}"
                }
            val result =
                runGradleTask(
                    projectDir = projectDir,
                    taskName = blockedTask,
                    enableConfigurationCache = true,
                    jvmOnly = false,
                    extraArgs =
                    listOf(
                        "-Plinkpoint.skipFilamentMaterials=true",
                        "-Dorg.gradle.unsafe.isolated-projects=true",
                    ),
                )
            assertTrue(
                "Expected $blockedTask to fail with -Plinkpoint.skipFilamentMaterials=true:\n${result.output}",
                result.exitCode != 0,
            )
            assertTrue(
                "Expected skipFilamentMaterials guard error message for $blockedTask:\n${result.output}",
                result.output.contains(
                    "linkpoint.skipFilamentMaterials=true cannot be used with packaging, bundle, APK, or device-test task(s): $expectedTaskPath",
                ),
            )
        }
    }

    private fun runGradleTask(
        projectDir: File,
        taskName: String,
        enableConfigurationCache: Boolean = false,
        jvmOnly: Boolean = true,
        importBuild: Boolean? = null,
        extraArgs: List<String> = emptyList(),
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
                taskName,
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
        command.addAll(extraArgs)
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
