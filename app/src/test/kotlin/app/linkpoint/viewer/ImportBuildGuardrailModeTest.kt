package app.linkpoint.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Properties

private val SPLIT_LOCALE_CATALOG_NAME = Regex("""^strings_.+\.xml$""")

/** Only the explicit exporter marker permits skipping full-checkout assertions. */
internal fun isExplicitSlimExport(start: File): Boolean {
    val root = generateSequence(start.absoluteFile) { it.parentFile }
        .firstOrNull { File(it, "settings.gradle.kts").isFile }
        ?: return false
    // A normal checkout with its CI workflow must never opt into the slim exception.
    if (File(root, ".github/workflows/ci.yml").isFile) return false
    val properties = File(root, "gradle.properties")
    if (!properties.isFile) return false
    val values = Properties()
    properties.reader().use { values.load(it) }
    return values.getProperty("linkpoint.exportedImportBuild") == "true"
}

/**
 * Resolves a locale string catalog under [resDir]/[localeDirName]/[catalogFileName].
 *
 * On normal checkouts this always returns the requested split catalog file so missing files
 * fail tests. Only on explicit slim exports ([isExplicitSlimExport]) when a split
 * `strings_*.xml` file is absent does it fall back to the merged `strings.xml` in the same
 * locale directory.
 */
internal fun resolveLocaleCatalogFile(
    resDir: File,
    localeDirName: String,
    catalogFileName: String,
): File {
    val candidate = File(File(resDir, localeDirName), catalogFileName)
    if (candidate.isFile || !SPLIT_LOCALE_CATALOG_NAME.matches(catalogFileName) || !isExplicitSlimExport(resDir)) {
        return candidate
    }
    val merged = File(File(resDir, localeDirName), "strings.xml")
    return if (merged.isFile) merged else candidate
}

/**
 * Resolves a relative `:app` locale catalog path (such as `"src/main/res/values/strings_shell.xml"`,
 * `"app/src/main/res/values/strings_shell.xml"`, or `"values/strings_shell.xml"`) using
 * [resolveLocaleCatalogFile] so explicit slim exports fall back to merged `strings.xml`.
 */
internal fun resolveAppLocaleCatalogFile(
    relativePath: String,
    baseDir: File = File("."),
): File {
    val normalized = relativePath.replace('\\', '/').trimStart('/')
    val stripped = normalized.removePrefix("app/")
    val resDirCandidates = listOf(
        File(baseDir, "src/main/res"),
        File(baseDir, "app/src/main/res"),
        File(baseDir, "../app/src/main/res"),
    )
    val resDir = resDirCandidates.firstOrNull { it.isDirectory }
        ?.toPath()
        ?.toAbsolutePath()
        ?.normalize()
        ?.toFile()
        ?: return listOf(
            File(baseDir, stripped),
            File(baseDir, "app/$stripped"),
            File(baseDir, "../app/$stripped"),
        ).firstOrNull { it.isFile } ?: File(baseDir, "app/$stripped")

    val resRelative = stripped.removePrefix("src/main/res/")
    val parts = resRelative.split('/')
    if (parts.size == 2 && parts[0].startsWith("values")) {
        return resolveLocaleCatalogFile(resDir, parts[0], parts[1])
    }
    return File(resDir, resRelative)
}

/** Convenience wrapper reading UTF-8 text from [resolveAppLocaleCatalogFile]. */
internal fun readAppLocaleCatalogText(
    relativePath: String,
    baseDir: File = File("."),
): String = resolveAppLocaleCatalogFile(relativePath, baseDir).readText()

class ImportBuildGuardrailModeTest {
    @Test
    fun missingProtectedFilesDoNotIdentifyASlimExport() {
        val root = Files.createTempDirectory("full-checkout-mode").toFile()
        try {
            File(root, "settings.gradle.kts").writeText("")
            File(root, "gradle.properties").writeText("org.gradle.jvmargs=-Xmx5120m\n")
            assertFalse(File(root, ".github/workflows/publish.yml").exists())
            assertFalse(isExplicitSlimExport(root))
            val _ = assertThrows(AssertionError::class.java) {
                assumeTrue(!isExplicitSlimExport(root))
                assertTrue(File(root, ".github/workflows/publish.yml").isFile)
            }
            // A local heap reduction must not disable repository checks either.
            File(root, "gradle.properties").writeText("org.gradle.jvmargs=-Xmx2560m\n")
            assertFalse(isExplicitSlimExport(root))
        } finally {
            val _ = root.deleteRecursively()
        }
    }

    @Test
    fun exporterMarkerSurvivesTestOverlayAndIsNotInferredFromCatalogFiles() {
        val root = Files.createTempDirectory("slim-checkout-mode").toFile()
        try {
            File(root, "settings.gradle.kts").writeText("")
            File(root, "gradle.properties").writeText("linkpoint.exportedImportBuild=true\n")
            val nested = File(root, "app/src/main/res")
            assertTrue(nested.mkdirs())
            assertTrue(isExplicitSlimExport(nested))
            val workflow = File(root, ".github/workflows/ci.yml")
            assertTrue(requireNotNull(workflow.parentFile).mkdirs())
            workflow.writeText("")
            assertFalse(isExplicitSlimExport(nested))
            assertTrue(workflow.delete())
            File(root, "gradle.properties").writeText("linkpoint.exportedImportBuild=false\n")
            assertFalse(isExplicitSlimExport(nested))
        } finally {
            val _ = root.deleteRecursively()
        }
    }

    @Test
    fun resolveLocaleCatalogFileStaysStrictOnNormalCheckoutAndFallsBackOnExplicitSlimExport() {
        val root = Files.createTempDirectory("locale-catalog-resolve").toFile()
        try {
            File(root, "settings.gradle.kts").writeText("")
            File(root, "gradle.properties").writeText("org.gradle.jvmargs=-Xmx5120m\n")
            val resDir = File(root, "app/src/main/res")
            val valuesDir = File(resDir, "values")
            assertTrue(valuesDir.mkdirs())
            val merged = File(valuesDir, "strings.xml").apply {
                writeText("<resources><string name=\"shell_key\">Merged</string></resources>")
            }

            // Normal checkout: missing split catalog must not fall back to strings.xml.
            val missingOnNormal = resolveLocaleCatalogFile(resDir, "values", "strings_shell.xml")
            assertEquals("strings_shell.xml", missingOnNormal.name)
            assertFalse(missingOnNormal.isFile)

            // Explicit slim export: missing split catalog falls back to merged strings.xml.
            File(root, "gradle.properties").writeText("linkpoint.exportedImportBuild=true\n")
            val fallbackOnSlim = resolveLocaleCatalogFile(resDir, "values", "strings_shell.xml")
            assertEquals(merged.absolutePath, fallbackOnSlim.absolutePath)
            assertTrue(fallbackOnSlim.isFile)

            // Explicit slim export with split file present still prefers the split file.
            val split = File(valuesDir, "strings_shell.xml").apply {
                writeText("<resources><string name=\"shell_key\">Split</string></resources>")
            }
            val presentOnSlim = resolveLocaleCatalogFile(resDir, "values", "strings_shell.xml")
            assertEquals(split.absolutePath, presentOnSlim.absolutePath)

            // Adding .github/workflows/ci.yml disables slim fallback even if property is set.
            assertTrue(split.delete())
            val workflow = File(root, ".github/workflows/ci.yml")
            assertTrue(requireNotNull(workflow.parentFile).mkdirs())
            workflow.writeText("")
            val strictWithCi = resolveLocaleCatalogFile(resDir, "values", "strings_shell.xml")
            assertEquals("strings_shell.xml", strictWithCi.name)
            assertFalse(strictWithCi.isFile)
        } finally {
            val _ = root.deleteRecursively()
        }
    }

    @Test
    fun resolveAppLocaleCatalogFileHandlesRepoRootAndAppModuleWorkingDirs() {
        val root = Files.createTempDirectory("app-locale-catalog-resolve").toFile()
        try {
            File(root, "settings.gradle.kts").writeText("")
            File(root, "gradle.properties").writeText("org.gradle.jvmargs=-Xmx5120m\n")
            val appDir = File(root, "app")
            val jaDir = File(appDir, "src/main/res/values-ja")
            assertTrue(jaDir.mkdirs())
            val mergedJa = File(jaDir, "strings.xml").apply {
                writeText("<resources><string name=\"shell_design_pack_link\">リンク</string></resources>")
            }

            // Normal checkout: no fallback from either repo root or app module dir.
            val normalFromRoot = resolveAppLocaleCatalogFile("src/main/res/values-ja/strings_shell.xml", baseDir = root)
            assertEquals("strings_shell.xml", normalFromRoot.name)
            assertFalse(normalFromRoot.isFile)
            val normalFromApp = resolveAppLocaleCatalogFile("app/src/main/res/values-ja/strings_shell.xml", baseDir = appDir)
            assertEquals("strings_shell.xml", normalFromApp.name)
            assertFalse(normalFromApp.isFile)

            // Explicit slim export: falls back from both repo root and app module dir.
            File(root, "gradle.properties").writeText("linkpoint.exportedImportBuild=true\n")
            val slimFromRoot = resolveAppLocaleCatalogFile("src/main/res/values-ja/strings_shell.xml", baseDir = root)
            assertEquals(mergedJa.absolutePath, slimFromRoot.absolutePath)
            val slimFromApp = resolveAppLocaleCatalogFile("values-ja/strings_shell.xml", baseDir = appDir)
            assertEquals(mergedJa.absolutePath, slimFromApp.absolutePath)
            assertTrue(readAppLocaleCatalogText("src/main/res/values-ja/strings_shell.xml", baseDir = root).contains("リンク"))
        } finally {
            val _ = root.deleteRecursively()
        }
    }
}
