import app.linkpoint.buildlogic.isImportBuild

plugins {
    id("linkpoint.android-library")
    alias(libs.plugins.android.library)
    // AGP 9 has built-in Kotlin support; do NOT apply org.jetbrains.kotlin.android.
    // Intentionally omits linkpoint.kotlin-compile-limiter and kotlin.compose so theme
    // tokens, palettes, layout packs, icons, and pure draw/shader helpers compile without
    // Compose IR overhead.
}

val isImportBuild = isImportBuild(project)
val hasCoreTestFixtures =
    !isImportBuild && isolated.rootProject.projectDirectory.dir("core/src/testFixtures").asFile.isDirectory
val hasViewerThemeTestSources =
    !isImportBuild && layout.projectDirectory.dir("src/test").asFile.isDirectory

android {
    namespace = "app.linkpoint.viewer.theme"
}

dependencies {
    api(project(":viewer-contracts"))
    implementation(project(":core"))
    api(platform(libs.compose.bom))
    api(libs.compose.ui)
    api(libs.compose.material3)
    implementation(libs.compose.icons.extended)
    implementation(libs.androidx.annotation)
    implementation(libs.androidx.core)
    if (hasViewerThemeTestSources) {
        if (hasCoreTestFixtures) {
            testImplementation(testFixtures(project(":core")))
        }
        testImplementation(libs.junit)
        testImplementation(libs.robolectric)
        testImplementation(libs.androidx.test.core.ktx)
        testImplementation(libs.androidx.test.ext.junit)
    }
}
