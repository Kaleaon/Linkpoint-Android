import app.linkpoint.buildlogic.isImportBuild

plugins {
    id("linkpoint.android-library")
    id("linkpoint.android-library-robolectric")
    id("linkpoint.kotlin-compile-limiter")
    alias(libs.plugins.android.library)
    // AGP 9 has built-in Kotlin support; do NOT apply org.jetbrains.kotlin.android.
    // Intentionally omits alias(libs.plugins.kotlin.compose) and kotlin.serialization
    // so ViewerHost and non-Compose runtime services compile without Compose or
    // serialization IR overhead.
}

val isImportBuild = isImportBuild(project)
val rootProjectDir = isolated.rootProject.projectDirectory
val hasCoreTestFixtures =
    !isImportBuild && rootProjectDir.dir("core/src/testFixtures").asFile.isDirectory
val hasWorldTestFixtures =
    !isImportBuild && rootProjectDir.dir("world/src/testFixtures").asFile.isDirectory
val hasViewerDataTestFixtures =
    !isImportBuild && rootProjectDir.dir("viewer-data/src/testFixtures").asFile.isDirectory
val hasViewerHostTestFixtures =
    !isImportBuild && layout.projectDirectory.dir("src/testFixtures").asFile.isDirectory
val hasViewerHostTestSources =
    !isImportBuild && layout.projectDirectory.dir("src/test").asFile.isDirectory

android {
    namespace = "app.linkpoint.viewer.host"

    testFixtures {
        enable = hasViewerHostTestFixtures
    }
}

dependencies {
    // api: ViewerHost exposes domain facade interfaces from :viewer-contracts in its public API.
    api(project(":viewer-contracts"))
    implementation(project(":core"))
    implementation(project(":world"))
    implementation(project(":viewer-data"))
    implementation(project(":media-audio"))
    implementation(libs.androidx.core)
    implementation(libs.androidx.core.google.shortcuts)
    implementation(libs.androidx.tracing)
    implementation(libs.androidx.appsearch)
    implementation(libs.androidx.appsearch.platform.storage)
    annotationProcessor(libs.androidx.appsearch.compiler)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.fragment)
    // Expose WorkManager (already pulled in transitively by androidx.glance:glance-appwidget in :app)
    // to :viewer-host without widening :app's compileClasspath or introducing unverified
    // transitive lifecycle-service 2.1.0 POM.
    implementation(libs.androidx.work.runtime) {
        isTransitive = false
    }
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.media3.session)
    implementation(libs.okhttp)
    implementation(libs.play.services.mlkit.language.id)
    implementation(libs.mlkit.translate)
    implementation(libs.mlkit.smart.reply) {
        // Smart Reply pulls bundled com.google.mlkit:language-id transitively; keep
        // language-id-common resolved via play-services-mlkit-language-id so
        // liblanguage_id_l2c_jni.so is not packaged into release APKs.
        exclude(group = "com.google.mlkit", module = "language-id")
    }
    implementation(libs.mlkit.genai.summarization)
    implementation(libs.play.services.mlkit.text.recognition)
    implementation(libs.zxing.core)
    implementation(libs.play.services.wearable)
    if (hasViewerHostTestFixtures) {
        testFixturesImplementation(project(":core"))
        testFixturesImplementation(project(":viewer-data"))
        testFixturesImplementation(libs.kotlinx.coroutines.android)
    }
    if (hasViewerHostTestSources) {
        testImplementation(libs.junit)
        testImplementation(libs.kotlinx.coroutines.test)
        if (hasCoreTestFixtures) {
            testImplementation(testFixtures(project(":core")))
        }
        if (hasWorldTestFixtures) {
            testImplementation(testFixtures(project(":world")))
        }
        if (hasViewerDataTestFixtures) {
            testImplementation(testFixtures(project(":viewer-data")))
        }
        testImplementation(libs.robolectric)
        testImplementation(libs.androidx.test.core.ktx)
        testImplementation(libs.androidx.test.ext.junit)
        testImplementation(libs.filament.android)
    }
}
