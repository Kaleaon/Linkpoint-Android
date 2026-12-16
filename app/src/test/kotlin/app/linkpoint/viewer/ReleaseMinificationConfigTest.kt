package app.linkpoint.viewer

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Verifies that the release build type enables R8 code/resource shrinking and
 * that `app/proguard-rules.pro` retains the reflective startup keep rules
 * required by Room (#577) and Firebase/ML Kit ComponentDiscovery (2.0.484).
 */
class ReleaseMinificationConfigTest {
    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile &&
                File(dir, "app/build.gradle.kts").isFile
            ) {
                return dir
            }
            dir = dir.parentFile
        }
        error("repo root (settings.gradle.kts + app/build.gradle.kts) not found above user.dir")
    }

    @Test
    fun releaseBuildTypeEnablesR8MinificationAndProguardRules() {
        val root = repoRoot()
        val buildGradle = File(root, "app/build.gradle.kts").readText()
        assertTrue(
            "release buildType must set isMinifyEnabled = true",
            buildGradle.contains("isMinifyEnabled = true"),
        )
        assertTrue(
            "release buildType must set isShrinkResources = true",
            buildGradle.contains("isShrinkResources = true"),
        )
        assertTrue(
            "release buildType must configure proguard-android-optimize.txt and proguard-rules.pro",
            buildGradle.contains(
                """proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")""",
            ),
        )
    }

    @Test
    fun proguardRulesKeepRoomAndFirebaseMlKitComponentRegistrars() {
        val root = repoRoot()
        val proguard = File(root, "app/proguard-rules.pro").readText()
        assertTrue(
            "R8 must keep Room database _Impl constructors (issue #577 pre-splash crash)",
            proguard.contains("-keep class **_Impl { <init>(...); }") &&
                proguard.contains("-keep class * extends androidx.room.RoomDatabase"),
        )
        assertTrue(
            "R8 must keep Firebase/ML Kit ComponentRegistrar implementations and constructors (2.0.484 crash)",
            proguard.contains("-keep class * implements com.google.firebase.components.ComponentRegistrar") &&
                proguard.contains("-keep class com.google.mlkit.common.internal.** { *; }"),
        )
        assertTrue(
            "R8 must preserve SourceFile and LineNumberTable attributes for retrace",
            proguard.contains("-keepattributes SourceFile,LineNumberTable"),
        )
    }
}
