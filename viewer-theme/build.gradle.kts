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

// Align transitive AndroidX artifacts pulled by compose-bom / viewer-host to the
// exact versions already verified in gradle/verification-metadata.xml.
configurations.configureEach {
    resolutionStrategy.eachDependency {
        when ("${requested.group}:${requested.name}") {
            "androidx.activity:activity",
            "androidx.activity:activity-ktx",
            -> useVersion(libs.versions.activityCompose.get())

            "androidx.core:core-ktx" -> useVersion("1.18.0")

            "androidx.emoji2:emoji2-views-helper" -> useVersion("1.4.0")

            "androidx.lifecycle:lifecycle-service",
            "androidx.lifecycle:lifecycle-viewmodel",
            -> useVersion(libs.versions.lifecycle.get())
        }
    }
}

dependencies {
    api(project(":viewer-host"))
    implementation(project(":core"))
    implementation(project(":viewer-data"))
    implementation(project(":media-audio"))
    api(platform(libs.compose.bom))
    api(libs.compose.ui)
    api(libs.compose.material3)
    api(libs.compose.icons.extended)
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
