plugins {
    id("linkpoint.android-library")
    alias(libs.plugins.android.library)
    // AGP 9 has built-in Kotlin support; do NOT apply org.jetbrains.kotlin.android.
    // Intentionally omits linkpoint.kotlin-compile-limiter and kotlin.compose so this
    // lightweight contract module compiles rapidly and without Compose IR overhead.
    alias(libs.plugins.kotlin.serialization)
}

val hasLocalTestSuites =
    rootProject.layout.projectDirectory.dir("app/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("world/src/test").asFile.isDirectory ||
        layout.projectDirectory.dir("src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("viewer-data/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("media-audio/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("viewer-host/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("core/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("mockgrid").asFile.isDirectory
val isImportBuild =
    providers.gradleProperty("linkpoint.importBuild").orNull?.toBoolean() == true ||
        !hasLocalTestSuites
val hasCoreTestFixtures =
    !isImportBuild && rootProject.layout.projectDirectory.dir("core/src/testFixtures").asFile.isDirectory
val hasViewerContractsTestSources =
    !isImportBuild && layout.projectDirectory.dir("src/test").asFile.isDirectory

android {
    namespace = "app.linkpoint.viewer.contracts"
}

dependencies {
    api(project(":core"))
    implementation(libs.androidx.core)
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
