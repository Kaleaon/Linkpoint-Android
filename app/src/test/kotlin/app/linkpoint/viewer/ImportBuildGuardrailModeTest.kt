package app.linkpoint.viewer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Properties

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
}
