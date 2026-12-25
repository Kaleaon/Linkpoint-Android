package app.linkpoint.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Behavioral regression tests ensuring `:core:benchmarkTest`, `:core:liveTest`, and
 * `-Plinkpoint.enableSpotless=false` preserve Gradle configuration-cache reuse.
 */
class BenchmarkConfigurationCacheTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun coreBenchmarkTestReusesConfigurationCacheWhenGitHubEnvChanges() {
        val projectCacheDir = tempFolder.newFolder("project-cache")

        val firstRun =
            runGradleDryRun(
                projectCacheDir = projectCacheDir,
                taskPath = ":core:benchmarkTest",
                envOverrides =
                mapOf(
                    "GITHUB_SHA" to "1111111111111111111111111111111111111111",
                    "GITHUB_REF_NAME" to "main",
                    "GITHUB_REF" to "refs/heads/main",
                ),
            )
        assertEquals(
            "Expected initial :core:benchmarkTest --dry-run to succeed:\n${firstRun.output}",
            0,
            firstRun.exitCode,
        )
        assertTrue(
            "Expected initial run to store a configuration cache entry:\n${firstRun.output}",
            firstRun.output.contains("Configuration cache entry stored."),
        )

        val secondRun =
            runGradleDryRun(
                projectCacheDir = projectCacheDir,
                taskPath = ":core:benchmarkTest",
                envOverrides =
                mapOf(
                    "GITHUB_SHA" to "2222222222222222222222222222222222222222",
                    "GITHUB_REF_NAME" to "feature/config-cache-reuse",
                    "GITHUB_REF" to "refs/heads/feature/config-cache-reuse",
                ),
            )
        assertEquals(
            "Expected second :core:benchmarkTest --dry-run to succeed:\n${secondRun.output}",
            0,
            secondRun.exitCode,
        )
        assertTrue(
            "Expected second run with different GITHUB_SHA/GITHUB_REF_NAME to reuse configuration cache:\n${secondRun.output}",
            secondRun.output.contains("Reusing configuration cache.") ||
                secondRun.output.contains("Configuration cache entry reused."),
        )
    }

    @Test
    fun disablingSpotlessReusesConfigurationCacheWhenRatchetPropertyChanges() {
        val projectCacheDir = tempFolder.newFolder("project-cache-spotless-disabled")

        val firstRun =
            runGradleDryRun(
                projectCacheDir = projectCacheDir,
                taskPath = ":core:benchmarkTest",
                extraArgs = listOf("-Plinkpoint.enableSpotless=false", "-PspotlessRatchetFrom=origin/main"),
            )
        assertEquals(
            "Expected initial :core:benchmarkTest --dry-run with Spotless disabled to succeed:\n${firstRun.output}",
            0,
            firstRun.exitCode,
        )
        assertTrue(
            "Expected initial run to store a configuration cache entry:\n${firstRun.output}",
            firstRun.output.contains("Configuration cache entry stored."),
        )

        val secondRun =
            runGradleDryRun(
                projectCacheDir = projectCacheDir,
                taskPath = ":core:benchmarkTest",
                extraArgs = listOf("-Plinkpoint.enableSpotless=false", "-PspotlessRatchetFrom=none"),
            )
        assertEquals(
            "Expected second :core:benchmarkTest --dry-run with different spotlessRatchetFrom to succeed:\n${secondRun.output}",
            0,
            secondRun.exitCode,
        )
        assertTrue(
            "Expected second run with Spotless disabled to ignore spotlessRatchetFrom and reuse configuration cache:\n${secondRun.output}",
            secondRun.output.contains("Reusing configuration cache.") ||
                secondRun.output.contains("Configuration cache entry reused."),
        )
    }

    @Test
    fun coreLiveTestReusesConfigurationCache() {
        val projectCacheDir = tempFolder.newFolder("project-cache-live-test")

        val firstRun =
            runGradleDryRun(
                projectCacheDir = projectCacheDir,
                taskPath = ":core:liveTest",
                extraArgs = listOf("-Plinkpoint.enableSpotless=false"),
            )
        assertEquals(
            "Expected initial :core:liveTest --dry-run to succeed:\n${firstRun.output}",
            0,
            firstRun.exitCode,
        )
        assertTrue(
            "Expected initial :core:liveTest --dry-run to store a configuration cache entry:\n${firstRun.output}",
            firstRun.output.contains("Configuration cache entry stored."),
        )

        val secondRun =
            runGradleDryRun(
                projectCacheDir = projectCacheDir,
                taskPath = ":core:liveTest",
                extraArgs = listOf("-Plinkpoint.enableSpotless=false"),
            )
        assertEquals(
            "Expected second :core:liveTest --dry-run to succeed:\n${secondRun.output}",
            0,
            secondRun.exitCode,
        )
        assertTrue(
            "Expected second :core:liveTest --dry-run to reuse configuration cache:\n${secondRun.output}",
            secondRun.output.contains("Reusing configuration cache.") ||
                secondRun.output.contains("Configuration cache entry reused."),
        )
    }

    private data class GradleResult(
        val exitCode: Int,
        val output: String,
    )

    private fun runGradleDryRun(
        projectCacheDir: File,
        taskPath: String,
        extraArgs: List<String> = emptyList(),
        envOverrides: Map<String, String> = emptyMap(),
    ): GradleResult {
        val repoRoot = resolveRepoRoot()
        val isWindows = System.getProperty("os.name").lowercase(Locale.ROOT).contains("win")
        val wrapper = repoRoot.resolve(if (isWindows) "gradlew.bat" else "gradlew")
        assertTrue("Gradle wrapper not found at ${wrapper.absolutePath}", wrapper.isFile)

        val command =
            buildList {
                add(wrapper.absolutePath)
                add(taskPath)
                add("--dry-run")
                add("-Plinkpoint.jvmOnly=true")
                addAll(extraArgs)
                add("--configuration-cache")
                add("--project-cache-dir")
                add(projectCacheDir.absolutePath)
                add("--no-daemon")
                add("--offline")
                add("--no-build-cache")
                add("-Dorg.gradle.jvmargs=-Xmx512m")
            }

        val outputFile = File.createTempFile("gradle-benchmark-cc-", ".log", tempFolder.root)
        val processBuilder =
            ProcessBuilder(command)
                .directory(repoRoot)
                .redirectErrorStream(true)
                .redirectOutput(outputFile)
        val env = processBuilder.environment()
        for ((key, value) in envOverrides) {
            env[key] = value
        }

        val process = processBuilder.start()
        val finished = process.waitFor(180, TimeUnit.SECONDS)
        if (!finished) {
            val _ = process.destroyForcibly()
            val partial = if (outputFile.isFile) outputFile.readText(Charsets.UTF_8) else ""
            throw AssertionError("Gradle $taskPath --dry-run timed out after 180s.\nOutput:\n$partial")
        }
        return GradleResult(
            exitCode = process.exitValue(),
            output = outputFile.readText(Charsets.UTF_8),
        )
    }

    private fun resolveRepoRoot(): File {
        var dir: File? = File(".").canonicalFile
        while (dir != null) {
            if (dir.resolve("settings.gradle.kts").isFile && dir.resolve("gradlew").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Could not locate repository root containing settings.gradle.kts from ${File(".").absolutePath}")
    }
}
