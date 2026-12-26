import app.linkpoint.buildlogic.isImportBuild

plugins {
    id("linkpoint.android-library")
    alias(libs.plugins.android.library)
    // AGP 9 has built-in Kotlin support; do NOT apply org.jetbrains.kotlin.android.
    // Intentionally omits linkpoint.kotlin-compile-limiter and kotlin.compose so this
    // lightweight contract module compiles rapidly and without Compose IR overhead.
    alias(libs.plugins.kotlin.serialization)
}

val isImportBuild = isImportBuild(project)
val hasCoreTestFixtures =
    !isImportBuild && isolated.rootProject.projectDirectory.dir("core/src/testFixtures").asFile.isDirectory
val hasViewerContractsTestSources =
    !isImportBuild && layout.projectDirectory.dir("src/test").asFile.isDirectory

android {
    namespace = "app.linkpoint.viewer.contracts"
}

dependencies {
    api(project(":core"))
    implementation(libs.androidx.annotation)
    implementation(libs.kotlinx.serialization.json)
    if (hasViewerContractsTestSources) {
        testImplementation(libs.junit)
        if (hasCoreTestFixtures) {
            testImplementation(testFixtures(project(":core")))
        }
        testImplementation(libs.robolectric)
        testImplementation(libs.androidx.test.core.ktx)
        testImplementation(libs.androidx.test.ext.junit)
    }
}
