package app.linkpoint.viewer

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.UiErrorMappingScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files

class UiErrorMappingScannerTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun resolveRepoRoot(): File {
        val start = File(System.getProperty("user.dir") ?: ".").canonicalFile
        var current: File? = start
        while (current != null) {
            if (File(current, "settings.gradle.kts").isFile && File(current, "viewer-host").isDirectory) {
                return current
            }
            current = current.parentFile
        }
        error("Could not locate repository root from $start")
    }

    @Test
    fun viewerHostAndWearHaveZeroRawMessageOrClassSimpleNameViolations() {
        val repoRoot = resolveRepoRoot()
        val files = UiErrorMappingScanner.resolveViewerHostAndWearFiles(repoRoot)
        assertTrue("Expected recursive host+Wear scan to find Kotlin files", files.size >= 20)
        assertTrue(
            "Expected Wear files in recursive host+Wear scan",
            files.any { (relPath, _) -> relPath.startsWith("wear/src/main/kotlin/") },
        )
        assertTrue(
            "Expected nested viewer-host files in recursive host+Wear scan",
            files.any { (relPath, _) -> relPath.startsWith("viewer-host/src/main/kotlin/app/linkpoint/viewer/chat/") },
        )
        assertFalse(
            "Non-UI excluded files must not be scanned",
            files.any { (relPath, _) -> relPath in UiErrorMappingScanner.NON_UI_HOST_EXCLUDED_FILES },
        )

        val report = UiErrorMappingScanner.scanViewerHostAndWear(files = files)
        assertTrue(
            "Recursive :viewer-host + :wear error-mapping guardrail failed:\n${report.formatFailures()}",
            report.isClean,
        )
    }

    @Test
    fun viewerControllersHaveZeroRawMessageOrClassSimpleNameViolations() {
        val repoRoot = resolveRepoRoot()
        assertTrue(
            "LEGACY_CONTROLLER_RAW_MESSAGE_ALLOWLIST must stay empty",
            UiErrorMappingScanner.LEGACY_CONTROLLER_RAW_MESSAGE_ALLOWLIST.isEmpty(),
        )
        val files = UiErrorMappingScanner.resolveViewerControllerFiles(repoRoot)
        val report = UiErrorMappingScanner.scanViewerControllers(controllerFiles = files)
        assertTrue(
            "Viewer controller error-mapping guardrail failed:\n${report.formatFailures()}",
            report.isClean,
        )
    }

    @Test
    fun manifestUiRootsHaveZeroRawMessageOrClassSimpleNameViolations() {
        assertTrue(
            "LEGACY_RAW_MESSAGE_ALLOWLIST must stay empty",
            UiErrorMappingScanner.LEGACY_RAW_MESSAGE_ALLOWLIST.isEmpty(),
        )
        val uiDirs = UiErrorMappingScanner.resolveUiDirs()
        val report = UiErrorMappingScanner.scanDirectories(
            uiDirs = uiDirs,
            allowlist = UiErrorMappingScanner.LEGACY_RAW_MESSAGE_ALLOWLIST,
        )
        assertTrue(
            "Manifest UI error-mapping guardrail failed:\n${report.formatFailures()}",
            report.isClean,
        )
    }

    @Test
    fun typedErrorProducersAndLocalizationHelpersPassRatchet() {
        val typedReport = UiErrorMappingScanner.scanTypedErrorProducers()
        assertTrue(
            "Typed error producer guardrail failed:\n${typedReport.formatFailures()}",
            typedReport.isClean,
        )
        val locReport = UiErrorMappingScanner.scanLocalizationHelpers()
        assertTrue(
            "Localization helper guardrail failed:\n${locReport.formatFailures()}",
            locReport.isClean,
        )
    }

    @Test
    fun scannerDetectsRawMessageAndSimpleNameWhileIgnoringDiagnosticLogsAndCentralMapper() {
        val tempRoot = Files.createTempDirectory("ui-error-scanner-test").toFile()
        try {
            val leakyFile = File(tempRoot, "LeakyUi.kt")
            leakyFile.writeText(
                """
                package test
                import android.util.Log
                fun handle(): String = try {
                    "ok"
                } catch (e: Exception) {
                    Log.w("Tag", "diag (${'$'}{e::class.java.simpleName}): ${'$'}{e.message}", e)
                    e.message ?: e::class.java.simpleName
                }
                """.trimIndent(),
            )
            val centralMapper = File(tempRoot, "LocalizedRawErrorMessages.kt")
            centralMapper.writeText(
                """
                package test
                fun map(): String = try {
                    "ok"
                } catch (e: Exception) {
                    e.message ?: "fallback"
                }
                """.trimIndent(),
            )

            val report = UiErrorMappingScanner.scanDirectory(tempRoot, allowlist = emptyMap())
            assertFalse(report.isClean)
            assertEquals(1, report.classSimpleNameViolations.size)
            assertEquals(1, report.unallowlistedRawMessageViolations.size)
            assertTrue(report.classSimpleNameViolations.single().filePath.endsWith("LeakyUi.kt"))
            assertTrue(report.unallowlistedRawMessageViolations.single().filePath.endsWith("LeakyUi.kt"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
