package app.linkpoint.viewer

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files

/**
 * Structural guardrail enforcing that Android app and library modules apply the shared
 * `build-logic` plugins (`linkpoint.build-logic`, `linkpoint.lint-limiter`, and
 * `linkpoint.kotlin-compile-limiter`) and that no module build script declares an inline
 * `BuildService` subclass (which can trigger configuration-order classloader mismatches).
 */
class BuildLogicPluginAdoptionGuardrailTest {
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
        error("Repository root (settings.gradle.kts + app/build.gradle.kts) not found above user.dir")
    }

    private fun readUtf8(file: File): String = Files.readString(file.toPath(), StandardCharsets.UTF_8)

    internal fun stripComments(script: String): String = COMMENT_OR_STRING_REGEX.replace(script) { match ->
        val token = match.value
        if (token.startsWith("\"")) token else "\n".repeat(token.count { it == '\n' })
    }

    internal fun parseIncludedModules(settingsScript: String): List<String> {
        val code = stripComments(settingsScript)
        return INCLUDE_MODULE_REGEX
            .findAll(code)
            .map { it.groupValues[1].trimStart(':') }
            .distinct()
            .toList()
    }

    internal fun validateModuleBuildScript(
        moduleName: String,
        buildScript: String,
    ): List<String> {
        val code = stripComments(buildScript)
        val violations = mutableListOf<String>()

        if (INLINE_BUILD_SERVICE_REGEX.containsMatchIn(code)) {
            violations +=
                "$moduleName/build.gradle.kts declares an inline BuildService subclass; " +
                "use the shared BuildService types from build-logic instead."
        }

        val isAndroidLibrary = ANDROID_LIBRARY_PLUGIN_REGEX.containsMatchIn(code)
        val isCoreAndroidApp = moduleName == "app" && ANDROID_APPLICATION_PLUGIN_REGEX.containsMatchIn(code)
        if (isAndroidLibrary || isCoreAndroidApp) {
            for (pluginId in REQUIRED_ANDROID_PLUGINS) {
                val pattern = Regex("""\bid\s*\(\s*"${Regex.escape(pluginId)}"\s*\)""")
                if (!pattern.containsMatchIn(code)) {
                    violations +=
                        "$moduleName/build.gradle.kts must apply id(\"$pluginId\") " +
                        "to share build-logic BuildServices and helpers."
                }
            }
        }

        return violations
    }

    internal fun validateRepository(root: File): List<String> {
        val settingsFile = File(root, "settings.gradle.kts")
        val modules = parseIncludedModules(readUtf8(settingsFile))
        val violations = mutableListOf<String>()
        for (moduleName in modules) {
            val modulePath = moduleName.replace(':', '/')
            val buildFile = File(root, "$modulePath/build.gradle.kts")
            if (!buildFile.isFile) {
                continue
            }
            violations += validateModuleBuildScript(moduleName, readUtf8(buildFile))
        }
        return violations
    }

    @Test
    fun allAndroidModulesApplySharedBuildLogicPluginsAndDeclareNoInlineBuildServices() {
        val root = repoRoot()
        val modules = parseIncludedModules(readUtf8(File(root, "settings.gradle.kts")))
        assertTrue("Expected :app in settings.gradle.kts", "app" in modules)
        assertTrue("Expected :world in settings.gradle.kts", "world" in modules)
        assertTrue("Expected :viewer-data in settings.gradle.kts", "viewer-data" in modules)
        assertTrue("Expected :media-audio in settings.gradle.kts", "media-audio" in modules)

        val violations = validateRepository(root)
        assertTrue(
            "Build-logic plugin adoption violations found:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun fixtureOmittingRequiredBuildLogicPluginFailsValidation() {
        val missingPluginScript =
            """
            plugins {
                id("linkpoint.build-logic")
                id("linkpoint.lint-limiter")
                alias(libs.plugins.android.library)
            }
            """.trimIndent()

        val violations = validateModuleBuildScript("new-android-lib", missingPluginScript)
        assertTrue(
            "Expected missing linkpoint.kotlin-compile-limiter violation, got: $violations",
            violations.any { it.contains("linkpoint.kotlin-compile-limiter") },
        )
    }

    @Test
    fun fixtureDeclaringInlineBuildServiceFailsValidation() {
        val inlineServiceScript =
            """
            import org.gradle.api.services.BuildService
            import org.gradle.api.services.BuildServiceParameters

            plugins {
                id("linkpoint.build-logic")
                id("linkpoint.lint-limiter")
                id("linkpoint.kotlin-compile-limiter")
                alias(libs.plugins.android.library)
            }

            abstract class LocalLintLimiter : BuildService<BuildServiceParameters.None>
            """.trimIndent()

        val violations = validateModuleBuildScript("viewer-data", inlineServiceScript)
        assertTrue(
            "Expected inline BuildService violation, got: $violations",
            violations.any { it.contains("inline BuildService") },
        )
    }

    @Test
    fun commentedOutPluginIdDoesNotSatisfyGuardrail() {
        val commentedPluginScript =
            """
            plugins {
                id("linkpoint.build-logic")
                // id("linkpoint.lint-limiter")
                id("linkpoint.kotlin-compile-limiter")
                alias(libs.plugins.android.library)
            }
            """.trimIndent()

        val violations = validateModuleBuildScript("media-audio", commentedPluginScript)
        assertTrue(
            "Expected commented-out linkpoint.lint-limiter to fail validation, got: $violations",
            violations.any { it.contains("linkpoint.lint-limiter") },
        )
    }

    private companion object {
        val REQUIRED_ANDROID_PLUGINS =
            listOf(
                "linkpoint.build-logic",
                "linkpoint.lint-limiter",
                "linkpoint.kotlin-compile-limiter",
            )

        val COMMENT_OR_STRING_REGEX =
            Regex("""\"\"\"[\s\S]*?\"\"\"|"(?:\\.|[^"\\])*"|//[^\n]*|/\*[\s\S]*?\*/""")

        val INCLUDE_MODULE_REGEX = Regex("""\binclude\s*\(\s*"([^"]+)"\s*\)""")

        val ANDROID_LIBRARY_PLUGIN_REGEX =
            Regex("""alias\s*\(\s*libs\.plugins\.android\.library\s*\)|\bid\s*\(\s*"com\.android\.library"\s*\)""")

        val ANDROID_APPLICATION_PLUGIN_REGEX =
            Regex(
                """alias\s*\(\s*libs\.plugins\.android\.application\s*\)|\bid\s*\(\s*"com\.android\.application"\s*\)""",
            )

        val INLINE_BUILD_SERVICE_REGEX =
            Regex("""\bclass\s+\w+[^{]*:\s*(?:org\.gradle\.api\.services\.)?BuildService\b""")
    }
}
