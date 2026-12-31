package app.linkpoint.buildlogic

import org.gradle.api.Project

/**
 * Repository-root-relative directory markers whose presence indicates a full checkout with local
 * test suites (rather than a slim `import-build` export).
 *
 * Must remain in exact parity with the root `hasLocalTestSuites` guard in `settings.gradle.kts`.
 */
val LOCAL_TEST_SUITE_MARKER_PATHS: List<String> =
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

/**
 * Returns `true` when any directory in [LOCAL_TEST_SUITE_MARKER_PATHS] exists under the root
 * project directory.
 *
 * Reads directory existence via `project.isolated.rootProject.projectDirectory` to preserve Gradle
 * configuration-cache invalidation semantics and Project Isolation compatibility.
 */
fun hasLocalTestSuites(project: Project): Boolean {
    val rootDir = project.isolated.rootProject.projectDirectory
    return LOCAL_TEST_SUITE_MARKER_PATHS.any { markerPath ->
        rootDir.dir(markerPath).asFile.isDirectory
    }
}

/**
 * Returns `true` when the build is running in slim `import-build` mode, either explicitly via
 * `-Plinkpoint.importBuild=true` or automatically when none of the local test-suite marker
 * directories exist under the root project directory.
 */
fun isImportBuild(project: Project): Boolean = project.providers.gradleProperty("linkpoint.importBuild").orNull?.toBoolean() == true ||
    !hasLocalTestSuites(project)
