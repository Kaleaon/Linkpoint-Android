plugins {
    id("linkpoint.android-library")
    alias(libs.plugins.android.library)
    // AGP 9 has built-in Kotlin support; do NOT apply org.jetbrains.kotlin.android.
    // Intentionally omits kotlin.compose so Compose semantics/layout test-support helpers
    // compile without Compose IR overhead and carry zero dependencies on :core, :app,
    // Filament, or WebRTC.
}

android {
    namespace = "app.linkpoint.compose.testsupport"
}

dependencies {
    api(platform(libs.compose.bom))
    api(libs.compose.ui)
    api(libs.compose.ui.test.junit4)
    api(libs.androidx.test.core.ktx)
    api(libs.androidx.test.ext.junit)

    constraints {
        // Align transitive lifecycle artifacts pulled by compose-ui-test / androidx.test to the
        // catalog version already verified in gradle/verification-metadata.xml.
        val lifecycleVersion = libs.versions.lifecycle.get()
        implementation("androidx.lifecycle:lifecycle-common:$lifecycleVersion")
        implementation("androidx.lifecycle:lifecycle-process:$lifecycleVersion")
        implementation("androidx.lifecycle:lifecycle-runtime:$lifecycleVersion")
    }
}
