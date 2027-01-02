import app.linkpoint.buildlogic.isImportBuild

plugins {
    id("linkpoint.android-library")
    alias(libs.plugins.android.library)
    // AGP 9 has built-in Kotlin support; do NOT apply org.jetbrains.kotlin.android.
    // Intentionally omits linkpoint.kotlin-compile-limiter, kotlin.compose, and
    // kotlin.serialization so UI coordinators, layout solvers, and state models compile
    // without Compose or serialization IR overhead.
}

val isImportBuild = isImportBuild(project)
val hasCoreTestFixtures =
    !isImportBuild && isolated.rootProject.projectDirectory.dir("core/src/testFixtures").asFile.isDirectory
val hasViewerUiStateTestSources =
    !isImportBuild && layout.projectDirectory.dir("src/test").asFile.isDirectory
val hasViewerUiStateTestFixtures =
    !isImportBuild && layout.projectDirectory.dir("src/testFixtures").asFile.isDirectory

android {
    namespace = "app.linkpoint.viewer.uistate"

    testFixtures {
        enable = hasViewerUiStateTestFixtures
    }
}

dependencies {
    implementation(project(":viewer-contracts"))
    implementation(project(":viewer-theme"))
    implementation(project(":core"))
    implementation(project(":viewer-data"))
    implementation(libs.androidx.annotation)
    implementation(libs.androidx.core)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.window)
    implementation(libs.kotlinx.coroutines.android)
    if (hasViewerUiStateTestFixtures) {
        if (hasCoreTestFixtures) {
            testFixturesImplementation(testFixtures(project(":core")))
        }
        testFixturesImplementation(project(":viewer-contracts"))
        testFixturesImplementation(project(":viewer-data"))
        testFixturesImplementation(project(":viewer-theme"))
        testFixturesImplementation(libs.kotlinx.serialization.json)
        testFixturesImplementation(libs.junit)
    }
    if (hasViewerUiStateTestSources) {
        if (hasCoreTestFixtures) {
            testImplementation(testFixtures(project(":core")))
        }
        testImplementation(libs.junit)
        testImplementation(libs.kotlinx.coroutines.test)
    }
}
