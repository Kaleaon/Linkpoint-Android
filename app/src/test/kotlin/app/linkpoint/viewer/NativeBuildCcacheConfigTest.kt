package app.linkpoint.viewer

import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Verifies native CMake `ccache` compiler launcher wiring, `release` vs. `benchmark` NDK
 * debug symbol levels in `app/build.gradle.kts`, and CMake 3.22.1 SDK caching in
 * `.github/actions/setup-android-sdk/action.yml`.
 */
class NativeBuildCcacheConfigTest {
    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile &&
                File(dir, "gradle/libs.versions.toml").isFile
            ) {
                return dir
            }
            dir = dir.parentFile
        }
        error("repo root (settings.gradle.kts + gradle/libs.versions.toml) not found above user.dir")
    }

    private fun stripGradleComments(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        val n = source.length
        while (i < n) {
            val ch = source[i]
            if (source.startsWith("\"\"\"", i)) {
                out.append("\"\"\"")
                i += 3
                while (i < n) {
                    if (source.startsWith("\"\"\"", i)) {
                        while (i + 3 < n && source[i + 3] == '"') {
                            out.append(source[i])
                            i++
                        }
                        out.append("\"\"\"")
                        i += 3
                        break
                    }
                    out.append(source[i])
                    i++
                }
                continue
            }
            if (ch == '"' || ch == '\'') {
                val quote = ch
                out.append(ch)
                i++
                while (i < n) {
                    val c = source[i]
                    out.append(c)
                    i++
                    if (c == '\\' && i < n) {
                        out.append(source[i])
                        i++
                    } else if (c == quote) {
                        break
                    }
                }
                continue
            }
            if (ch == '/' && i + 1 < n && source[i + 1] == '/') {
                i += 2
                while (i < n && source[i] != '\n') {
                    i++
                }
                continue
            }
            if (ch == '/' && i + 1 < n && source[i + 1] == '*') {
                var depth = 1
                i += 2
                out.append(' ')
                while (i < n && depth > 0) {
                    if (source[i] == '/' && i + 1 < n && source[i + 1] == '*') {
                        depth++
                        i += 2
                    } else if (source[i] == '*' && i + 1 < n && source[i + 1] == '/') {
                        depth--
                        i += 2
                    } else {
                        if (source[i] == '\n') {
                            out.append('\n')
                        }
                        i++
                    }
                }
                continue
            }
            out.append(ch)
            i++
        }
        return out.toString()
    }

    private fun extractBalancedBlock(source: String, headerPattern: Regex): String? {
        val match = headerPattern.find(source) ?: return null
        val block = StringBuilder()
        var depth = 0
        var started = false
        for (i in match.range.last until source.length) {
            val ch = source[i]
            if (!started) {
                if (ch == '{') {
                    started = true
                    depth = 1
                }
                continue
            }
            when (ch) {
                '{' -> {
                    depth++
                    block.append(ch)
                }

                '}' -> {
                    depth--
                    if (depth == 0) {
                        return block.toString()
                    }
                    block.append(ch)
                }

                else -> block.append(ch)
            }
        }
        return null
    }

    @Test
    fun releaseRetainsFullDebugSymbolsBenchmarkDisablesSymbolsAndCcacheSdkCmakeAreWired() {
        val root = repoRoot()
        val appBuild = stripGradleComments(Files.readString(File(root, "app/build.gradle.kts").toPath()))
        val buildTypesBlock = extractBalancedBlock(appBuild, Regex("""\bbuildTypes\s*\{"""))
        assertTrue("app/build.gradle.kts must declare a buildTypes block", buildTypesBlock != null)

        val releaseBlock = extractBalancedBlock(buildTypesBlock!!, Regex("""\brelease\s*\{"""))
        assertTrue("app/build.gradle.kts must declare a release buildType block", releaseBlock != null)
        assertTrue(
            "release buildType must retain arm64-v8a and armeabi-v7a ABI filters and debugSymbolLevel = FULL",
            Regex("""abiFilters\s*\+=\s*listOf\("arm64-v8a",\s*"armeabi-v7a"\)""").find(releaseBlock!!) != null &&
                Regex("""debugSymbolLevel\s*=\s*"FULL"""").find(releaseBlock) != null,
        )

        val benchmarkBlock = extractBalancedBlock(buildTypesBlock, Regex("""create\("benchmark"\)\s*\{"""))
        assertTrue("app/build.gradle.kts must declare a benchmark buildType block", benchmarkBlock != null)
        val benchmarkNdkBlock = extractBalancedBlock(benchmarkBlock!!, Regex("""\bndk\s*\{"""))
        assertTrue("benchmark buildType must declare an ndk block", benchmarkNdkBlock != null)
        assertTrue(
            "benchmark buildType ndk block must override debugSymbolLevel to NONE",
            Regex("""debugSymbolLevel\s*=\s*"NONE"""").find(benchmarkNdkBlock!!) != null,
        )

        assertTrue(
            "app/build.gradle.kts must support configuration-cache-safe ccache compiler launcher wiring",
            Regex("""(?:providers\s*)?\.gradleProperty\("linkpoint\.ccachePath"\)""").find(appBuild) != null &&
                Regex("""(?:providers\s*)?\.environmentVariable\("LINKPOINT_CCACHE_BIN"\)""").find(appBuild) != null &&
                appBuild.contains("-DCMAKE_C_COMPILER_LAUNCHER=\$ccachePath") &&
                appBuild.contains("-DCMAKE_CXX_COMPILER_LAUNCHER=\$ccachePath"),
        )

        val sdkActionFile = File(root, ".github/actions/setup-android-sdk/action.yml")
        Assume.assumeTrue(
            "Full repository checkout required for .github/actions/setup-android-sdk/action.yml verification",
            !isExplicitSlimExport(root),
        )
        val sdkAction = Files.readString(sdkActionFile.toPath())
        assertTrue(
            ".github/actions/setup-android-sdk/action.yml must cache, install, verify, and symlink cmake/3.22.1",
            sdkAction.contains("/cmake/3.22.1") &&
                sdkAction.contains("CMAKE_VERSION=\"3.22.1\"") &&
                sdkAction.contains("\"cmake;\$CMAKE_VERSION\"") &&
                sdkAction.contains("cmake/\$CMAKE_VERSION/bin/cmake") &&
                sdkAction.contains("ln -s \"\$SDK_CACHE_DIR/cmake/\$CMAKE_VERSION\" \"\$SDK_DIR/cmake/\$CMAKE_VERSION\""),
        )
    }

    @Test
    fun skipNativeBuildPropertyDefaultsFalseGatesNdkAndBlocksPackagingTasks() {
        val root = repoRoot()
        val appBuild = stripGradleComments(Files.readString(File(root, "app/build.gradle.kts").toPath()))

        assertTrue(
            "app/build.gradle.kts must read linkpoint.skipNativeBuild via providers.gradleProperty defaulting to false",
            Regex(
                """val\s+skipNativeBuild\s*=\s*providers\s*\.\s*gradleProperty\("linkpoint\.skipNativeBuild"\)\s*\.\s*map\s*\{\s*it\.equals\("true",\s*ignoreCase\s*=\s*true\)\s*\}\s*\.\s*orElse\(false\)\s*\.\s*get\(\)""",
            ).find(appBuild) != null,
        )

        val skipGuardBlock = extractBalancedBlock(appBuild, Regex("""\bif\s*\(\s*skipNativeBuild\s*\)\s*\{"""))
        assertTrue(
            "app/build.gradle.kts must fail fast when skipNativeBuild is enabled for packaging/JNI/device-test tasks",
            skipGuardBlock != null &&
                skipGuardBlock.contains("tasks.configureEach") &&
                skipGuardBlock.contains("blockedSkipNativeTaskPattern") &&
                skipGuardBlock.contains("GradleException") &&
                skipGuardBlock.contains("assemble") &&
                skipGuardBlock.contains("bundle") &&
                skipGuardBlock.contains("package") &&
                skipGuardBlock.contains("connected") &&
                skipGuardBlock.contains("externalNativeBuild") &&
                skipGuardBlock.contains("JniLib"),
        )

        assertTrue(
            "app/build.gradle.kts must gate ndkVersion behind !skipNativeBuild",
            Regex("""if\s*\(\s*!skipNativeBuild\s*\)\s*\{\s*ndkVersion\s*=\s*"28\.2\.13676358"\s*\}""").find(appBuild) != null,
        )
        assertTrue(
            "app/build.gradle.kts must gate externalNativeBuild cmake path behind !skipNativeBuild",
            Regex(
                """if\s*\(\s*!skipNativeBuild\s*\)\s*\{\s*externalNativeBuild\s*\{\s*cmake\s*\{\s*path\s*=\s*file\("src/main/cpp/CMakeLists\.txt"\)\s*\}\s*\}\s*\}""",
            ).find(appBuild) != null,
        )
    }

    @Test
    fun skipFilamentMaterialsPropertyDefaultsFalseGatesStagingAndBlocksPackagingTasks() {
        val root = repoRoot()
        val appBuild = stripGradleComments(Files.readString(File(root, "app/build.gradle.kts").toPath()))

        assertTrue(
            "app/build.gradle.kts must read linkpoint.skipFilamentMaterials via providers.gradleProperty defaulting to false",
            Regex(
                """val\s+skipFilamentMaterials\s*=\s*providers\s*\.\s*gradleProperty\("linkpoint\.skipFilamentMaterials"\)\s*\.\s*map\s*\{\s*it\.equals\("true",\s*ignoreCase\s*=\s*true\)\s*\}\s*\.\s*orElse\(false\)\s*\.\s*get\(\)""",
            ).find(appBuild) != null,
        )

        val skipGuardBlock = extractBalancedBlock(appBuild, Regex("""\bif\s*\(\s*skipFilamentMaterials\s*\)\s*\{"""))
        assertTrue(
            "app/build.gradle.kts must fail fast when skipFilamentMaterials is enabled for packaging/bundle/APK/device-test tasks",
            skipGuardBlock != null &&
                skipGuardBlock.contains("tasks.configureEach") &&
                skipGuardBlock.contains("blockedSkipFilamentMaterialsTaskPattern") &&
                skipGuardBlock.contains("GradleException") &&
                skipGuardBlock.contains("assemble") &&
                skipGuardBlock.contains("bundle") &&
                skipGuardBlock.contains("package") &&
                skipGuardBlock.contains("connected") &&
                skipGuardBlock.contains("Atd.*AndroidTest"),
        )

        assertTrue(
            "app/build.gradle.kts must gate stage<Variant>FilamentMaterialsAssets behind compileFilamentMaterials != null && !skipFilamentMaterials",
            Regex("""if\s*\(\s*compileFilamentMaterials\s*!=\s*null\s*&&\s*!skipFilamentMaterials\s*\)\s*\{""").find(appBuild) != null,
        )
    }

    @Test
    fun resolvedCcachePathProviderPrefersGradlePropertyThenEnvVarBeforePathScan() {
        val root = repoRoot()
        val appBuild = stripGradleComments(Files.readString(File(root, "app/build.gradle.kts").toPath()))
        val providerBlockMatch =
            Regex("""val\s+resolvedCcachePathProvider\s*=\s*if\s*\(\s*disableCcache\s*\)\s*\{[\s\S]*?\}\s*else\s*\{""")
                .find(appBuild)
        assertTrue(
            "app/build.gradle.kts must declare resolvedCcachePathProvider",
            providerBlockMatch != null,
        )
        val elseBlock =
            extractBalancedBlock(
                appBuild.substring(providerBlockMatch!!.range.first),
                Regex("""\}\s*else\s*\{"""),
            )
        assertTrue(
            "resolvedCcachePathProvider must have an else block with the ccache provider chain",
            elseBlock != null,
        )
        val gradlePropMatch =
            Regex("""(?:providers\s*)?\.\s*gradleProperty\("linkpoint\.ccachePath"\)""").find(elseBlock!!)
        val envVarMatch =
            Regex("""(?:providers\s*)?\.\s*environmentVariable\("LINKPOINT_CCACHE_BIN"\)""").find(elseBlock)
        val pathProviderMatch = Regex("""\bpathCcacheProvider\b""").find(elseBlock)

        assertTrue(
            "resolvedCcachePathProvider must check linkpoint.ccachePath, LINKPOINT_CCACHE_BIN, and pathCcacheProvider",
            gradlePropMatch != null && envVarMatch != null && pathProviderMatch != null,
        )
        assertTrue(
            "resolvedCcachePathProvider must evaluate linkpoint.ccachePath before LINKPOINT_CCACHE_BIN",
            gradlePropMatch!!.range.first < envVarMatch!!.range.first,
        )
        assertTrue(
            "resolvedCcachePathProvider must evaluate LINKPOINT_CCACHE_BIN before pathCcacheProvider to avoid fingerprinting PATH in CI",
            envVarMatch.range.first < pathProviderMatch!!.range.first,
        )
    }
}
