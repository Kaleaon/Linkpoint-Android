import app.linkpoint.buildlogic.isImportBuild

plugins {
    id("linkpoint.android-compose-library")
    id("linkpoint.android-library-robolectric")
    alias(libs.plugins.android.library)
    // AGP 9 has built-in Kotlin support; do NOT apply org.jetbrains.kotlin.android.
    // linkpoint.android-compose-library applies org.jetbrains.kotlin.plugin.compose.
}

val isImportBuild = isImportBuild(project)
val rootProjectDir = isolated.rootProject.projectDirectory
val hasCoreTestFixtures =
    !isImportBuild && rootProjectDir.dir("core/src/testFixtures").asFile.isDirectory
val hasWorldTestFixtures =
    !isImportBuild && rootProjectDir.dir("world/src/testFixtures").asFile.isDirectory
val hasViewerUiStateTestFixtures =
    !isImportBuild && rootProjectDir.dir("viewer-ui-state/src/testFixtures").asFile.isDirectory
val hasViewerDataTestFixtures =
    !isImportBuild && rootProjectDir.dir("viewer-data/src/testFixtures").asFile.isDirectory
val hasViewerHostTestFixtures =
    !isImportBuild && rootProjectDir.dir("viewer-host/src/testFixtures").asFile.isDirectory
val hasFeatureWorldToolsTestSources =
    !isImportBuild && layout.projectDirectory.dir("src/test").asFile.isDirectory

android {
    namespace = "app.linkpoint.feature.worldtools"
}

dependencies {
    implementation(project(":viewer-contracts"))
    implementation(project(":viewer-theme"))
    implementation(project(":viewer-ui-state"))
    implementation(project(":viewer-ui-components"))
    implementation(project(":viewer-host-ui"))
    implementation(project(":feature-build-studio"))
    implementation(project(":feature-inventory"))
    implementation(project(":feature-settings"))
    implementation(project(":core"))
    implementation(project(":world"))
    implementation(project(":viewer-data"))
    implementation(project(":media-audio"))
    implementation(project(":viewer-host"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.annotation)
    implementation(libs.androidx.core)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.webkit)
    implementation(libs.camerax.core)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)
    if (hasFeatureWorldToolsTestSources) {
        if (hasCoreTestFixtures) {
            testImplementation(testFixtures(project(":core")))
        }
        if (hasWorldTestFixtures) {
            testImplementation(testFixtures(project(":world")))
        }
        if (hasViewerUiStateTestFixtures) {
            testImplementation(testFixtures(project(":viewer-ui-state")))
        }
        if (hasViewerDataTestFixtures) {
            testImplementation(testFixtures(project(":viewer-data")))
        }
        if (hasViewerHostTestFixtures) {
            testImplementation(testFixtures(project(":viewer-host")))
        }
        testImplementation(platform(libs.compose.bom))
        testImplementation(libs.junit)
        testImplementation(libs.kotlinx.coroutines.test)
        testImplementation(libs.robolectric)
        testImplementation(libs.androidx.test.core.ktx)
        testImplementation(libs.androidx.test.ext.junit)
        testImplementation(libs.compose.ui.test.junit4)
        debugImplementation(platform(libs.compose.bom))
        debugImplementation(libs.compose.ui.test.manifest)
    }
}
