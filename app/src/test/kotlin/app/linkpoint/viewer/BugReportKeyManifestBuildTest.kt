package app.linkpoint.viewer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Build-script integrity checks ensuring `BUG_REPORT_KEY` is stamped post-compile into
 * `SingleArtifact.MERGED_MANIFEST` metadata instead of `BuildConfig`, keeping release
 * compilation caches reusable between verification and publishing.
 */
class BugReportKeyManifestBuildTest {
    private fun repoRoot(): File {
        val userDir = System.getProperty("user.dir") ?: "."
        var dir: File? = File(userDir).canonicalFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "app/build.gradle.kts").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Could not locate repository root from $userDir")
    }

    private fun stripGradleComments(source: String): String = source
        .replace(Regex("""/\*[\s\S]*?\*/"""), "")
        .replace(Regex("""(?m)^\s*//.*$"""), "")

    @Test
    fun bugReportKeyIsStampedIntoMergedManifestPostCompileNotBuildConfig() {
        val appBuild = stripGradleComments(Files.readString(File(repoRoot(), "app/build.gradle.kts").toPath()))
        assertFalse(
            "app/build.gradle.kts must not declare BuildConfig.BUG_REPORT_KEY so verify and publish share release compile caches",
            appBuild.contains("""buildConfigField("String", "BUG_REPORT_KEY""""),
        )
        assertTrue(
            "app/build.gradle.kts must keep BUG_REPORT_ENDPOINT in defaultConfig",
            appBuild.contains("""buildConfigField("String", "BUG_REPORT_ENDPOINT""""),
        )
        assertTrue(
            "app/build.gradle.kts must stamp BUG_REPORT_KEY via StampManifestBugReportKeyTask on SingleArtifact.MERGED_MANIFEST",
            appBuild.contains("import app.linkpoint.buildlogic.StampManifestBugReportKeyTask") &&
                appBuild.contains("StampManifestBugReportKeyTask") &&
                appBuild.contains("SingleArtifact.MERGED_MANIFEST"),
        )
        assertTrue(
            "app/build.gradle.kts must preserve debug/release key precedence and dotenv lookup",
            appBuild.contains("""gradleProperty("debugBugReportKey")""") &&
                appBuild.contains("""gradleProperty("bugReportKey")""") &&
                appBuild.contains("""environmentVariable("BUG_REPORT_KEY")""") &&
                appBuild.contains("StampManifestBugReportKeyTask.readDotEnvValue"),
        )
        assertTrue(
            "app/build.gradle.kts must wire debug and release variants to StampManifestBugReportKeyTask without stamping benchmark",
            appBuild.contains("""withBuildType("debug")""") &&
                appBuild.contains("""withBuildType("release")""") &&
                !appBuild.contains("""withBuildType("benchmark")"""),
        )
    }
}
