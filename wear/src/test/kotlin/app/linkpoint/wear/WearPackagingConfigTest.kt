package app.linkpoint.wear

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Verifies release APK packaging invariants in `wear/build.gradle.kts`:
 * - `packaging.dex.useLegacyPackaging = true` compresses unminified `classes*.dex` inside the APK
 *   so the Wear OS release APK stays well below the 50 MiB CI release ceiling while
 *   `isMinifyEnabled = false`.
 * - The `release` build type keeps `isMinifyEnabled = false` and `isShrinkResources = false` per
 *   the repository no-R8 policy.
 */
class WearPackagingConfigTest {
    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile &&
                File(dir, "wear/build.gradle.kts").isFile
            ) {
                return dir
            }
            dir = dir.parentFile
        }
        error("repo root (settings.gradle.kts + wear/build.gradle.kts) not found above user.dir")
    }

    private fun stripComments(script: String): String = script
        .replace(Regex("""/\*.*?\*/""", setOf(RegexOption.DOT_MATCHES_ALL)), "")
        .replace(Regex("""(?m)//.*$"""), "")

    private fun extractBlock(
        script: String,
        blockName: String,
    ): String {
        val match =
            Regex("""\b${Regex.escape(blockName)}\s*\{""").find(script)
                ?: error("Expected `$blockName { ... }` block in wear/build.gradle.kts")
        val openBraceIndex = match.range.last
        var depth = 0
        for (i in openBraceIndex until script.length) {
            when (script[i]) {
                '{' -> depth++

                '}' -> {
                    depth--
                    if (depth == 0) {
                        return script.substring(openBraceIndex + 1, i)
                    }
                }
            }
        }
        error("Unclosed `$blockName {` block in wear/build.gradle.kts")
    }

    @Test
    fun packagingCompressesDexWithLegacyPackaging() {
        val wearBuild = stripComments(Files.readString(File(repoRoot(), "wear/build.gradle.kts").toPath()))
        val packagingBlock = extractBlock(wearBuild, "packaging")
        assertTrue(
            "wear/build.gradle.kts must set packaging.dex.useLegacyPackaging = true to compress unminified DEX files",
            Regex("""dex\s*\{\s*useLegacyPackaging\s*=\s*true\s*\}""").find(packagingBlock) != null,
        )
    }

    @Test
    fun releaseBuildTypePreservesNoR8Policy() {
        val wearBuild = stripComments(Files.readString(File(repoRoot(), "wear/build.gradle.kts").toPath()))
        val buildTypesBlock = extractBlock(wearBuild, "buildTypes")
        val releaseBlock = extractBlock(buildTypesBlock, "release")
        assertTrue(
            "wear/build.gradle.kts release build type must keep isMinifyEnabled = false per the no-R8 policy",
            Regex("""\bisMinifyEnabled\s*=\s*false\b""").find(releaseBlock) != null,
        )
        assertTrue(
            "wear/build.gradle.kts release build type must keep isShrinkResources = false per the no-R8 policy",
            Regex("""\bisShrinkResources\s*=\s*false\b""").find(releaseBlock) != null,
        )
    }
}
