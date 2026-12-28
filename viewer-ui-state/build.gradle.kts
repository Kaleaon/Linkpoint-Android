import app.linkpoint.buildlogic.isImportBuild

plugins {
    id("linkpoint.android-library")
    alias(libs.plugins.android.library)
    // AGP 9 has built-in Kotlin support; do NOT apply org.jetbrains.kotlin.android.
    // Intentionally omits linkpoint.kotlin-compile-limiter and kotlin.compose so UI
    // coordinators, layout solvers, and state models compile without Compose IR overhead.
    alias(libs.plugins.kotlin.serialization)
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
    api(project(":viewer-contracts"))
    api(project(":viewer-theme"))
    implementation(project(":core"))
    implementation(project(":viewer-data"))
    implementation(project(":media-audio"))
    implementation(project(":world"))
    implementation(libs.androidx.annotation)
    implementation(libs.androidx.core)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.window)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    if (hasViewerUiStateTestFixtures) {
        testFixturesImplementation(project(":viewer-data"))
    }
    if (hasViewerUiStateTestSources) {
        if (hasCoreTestFixtures) {
            testImplementation(testFixtures(project(":core")))
        }
        testImplementation(libs.junit)
        testImplementation(libs.kotlinx.coroutines.test)
        testImplementation(libs.robolectric)
        testImplementation(libs.androidx.test.core.ktx)
        testImplementation(libs.androidx.test.ext.junit)
    }
}
