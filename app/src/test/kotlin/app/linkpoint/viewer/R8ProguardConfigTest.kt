package app.linkpoint.viewer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Verifies the R8 full-mode configuration across `app/proguard-rules.pro`,
 * `app/build.gradle.kts`, and `gradle.properties`.
 */
class R8ProguardConfigTest {

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "app/build.gradle.kts").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Could not locate repository root from ${System.getProperty("user.dir")}")
    }

    @Test
    fun proguardRulesPreserveJniAndReflectiveStartupClassesWithoutBlanketDontWarn() {
        val proguardFile = File(repoRoot(), "app/proguard-rules.pro")
        assertTrue("app/proguard-rules.pro must exist", proguardFile.isFile)
        val rules = proguardFile.readText(Charsets.UTF_8)

        assertTrue(
            "JNI bridge NativeVoiceApmBridge must be kept",
            rules.contains("-keep class app.linkpoint.viewer.voice.NativeVoiceApmBridge { *; }"),
        )
        assertTrue(
            "JNI bridge NativeTextureCompressor must be kept",
            rules.contains("-keep class app.linkpoint.viewer.world.NativeTextureCompressor { *; }"),
        )
        assertTrue(
            "Room database _Impl constructors must be kept (#577)",
            rules.contains("-keep class **_Impl { <init>(...); }") &&
                rules.contains("-keep class * extends androidx.room.RoomDatabase { <init>(...); }"),
        )
        assertTrue(
            "AndroidX Startup Initializer implementations must be kept",
            rules.contains("-keep class * implements androidx.startup.Initializer { <init>(...); }"),
        )
        assertTrue(
            "WorkManager ListenableWorker constructors must be kept",
            rules.contains("-keep class * extends androidx.work.ListenableWorker { <init>(...); }"),
        )
        assertTrue(
            "ML Kit common.internal and Firebase ComponentRegistrar constructors must be kept (2.0.484)",
            rules.contains("-keep class com.google.mlkit.common.internal.** { *; }") &&
                rules.contains("-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(...); }"),
        )
        assertFalse(
            "Blanket -dontwarn rules must not be added to app/proguard-rules.pro",
            rules.lineSequence().any { it.trim().startsWith("-dontwarn") },
        )
    }

    @Test
    fun gradlePropertiesKeepsR8FullModeActive() {
        val props = File(repoRoot(), "gradle.properties").readText(Charsets.UTF_8)
        assertFalse(
            "gradle.properties must not disable R8 full mode",
            props.contains("android.enableR8.fullMode=false"),
        )
    }
}
