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
}
