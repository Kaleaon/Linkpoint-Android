package app.linkpoint.viewer.ui

import app.linkpoint.core.UiErrorMappingScanner
import app.linkpoint.core.UiErrorMappingScanner.ViolationKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * CI static guardrail enforcing user-facing error mapping across
 * `app/src/main/kotlin/app/linkpoint/viewer/ui/`:
 * - Zero `::class.simpleName` fallbacks in user-facing UI error strings.
 * - Ratcheted allowlist for remaining legacy raw `Throwable.message` UI files, rejecting any new
 *   unallowlisted leaks, ceiling increases, or stale allowlist entries.
 */
class UiErrorMappingGuardrailTest {

    @Test
    fun viewerUiHasNoClassSimpleNameOrUnallowlistedRawThrowableMessageLeaks() {
        val uiDir = UiErrorMappingScanner.resolveUiDir()
        val report = UiErrorMappingScanner.scanDirectory(uiDir)
        assertTrue(report.formatFailures(), report.isClean)
    }

    @Test
    fun viewerControllersHaveNoClassSimpleNameOrRawThrowableMessageLeaks() {
        val viewerDir = UiErrorMappingScanner.resolveViewerDir()
        val report = UiErrorMappingScanner.scanViewerControllers(viewerDir)
        assertTrue(report.formatFailures(), report.isClean)
    }

    @Test
    fun migratedHighTrafficAndSimpleNameFilesAreAbsentFromLegacyAllowlist() {
        val migratedFiles = setOf(
            "AppearancePicker.kt",
            "AssetUploadBulkQueue.kt",
            "AutoReplaceSettingsScreen.kt",
            "BackupRestoreResetSection.kt",
            "BuildStudioContentsTab.kt",
            "BuildStudioMediaSection.kt",
            "BuildStudioPbrSection.kt",
            "BuildStudioScriptRecompileSheet.kt",
            "BuildStudioSheet.kt",
            "BulkUploadRunner.kt",
            "CameraTextureCaptureDialog.kt",
            "CockpitDragAndDrop.kt",
            "DestinationScreens.kt",
            "EepCameraLightingCaptureDialog.kt",
            "EepEditorDialog.kt",
            "GestureEditorDialog.kt",
            "GroupAdminPanels.kt",
            "InventoryLinkManagerSheet.kt",
            "InventorySharePickerSheet.kt",
            "LslScriptEditorDialog.kt",
            "MeshUploadDialog.kt",
            "PlanetScreen.kt",
            "ShapeXmlImportPreviewSheet.kt",
            "SnapshotPreviewSheet.kt",
            "WorldAoDrawer.kt",
        )
        val stillAllowlisted = migratedFiles.intersect(UiErrorMappingScanner.LEGACY_RAW_MESSAGE_ALLOWLIST.keys)
        assertTrue(
            "Migrated files must not remain in LEGACY_RAW_MESSAGE_ALLOWLIST: $stillAllowlisted",
            stillAllowlisted.isEmpty(),
        )
    }

    @Test
    fun scannerCatchesClassSimpleNameAndRawThrowableMessageLeaks() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            import android.util.Log
            class SampleScreen {
                fun badCatch(ctx: Context): String {
                    return try {
                        riskyOp()
                    } catch (e: Exception) {
                        e.message ?: e::class.simpleName.orEmpty()
                    }
                }
                fun badOnFailure(res: Result<Unit>): String? {
                    var errorText: String? = null
                    res.onFailure { err ->
                        errorText = err.message ?: "fallback"
                    }
                    return errorText
                }
                fun badExceptionOrNull(res: Result<Unit>): String? = res.exceptionOrNull()?.message
                fun badJavaSimpleName(t: Throwable): String = t::class.java.simpleName
            }
            """.trimIndent()

        val violations = UiErrorMappingScanner.scanSource("SampleScreen.kt", sample)
        val simpleNameViolations = violations.filter { it.kind == ViolationKind.CLASS_SIMPLE_NAME }
        val rawMessageViolations = violations.filter { it.kind == ViolationKind.RAW_THROWABLE_MESSAGE }

        assertEquals(listOf(8, 19), simpleNameViolations.map { it.lineNumber })
        assertEquals(listOf(8, 14, 18), rawMessageViolations.map { it.lineNumber })
    }

    @Test
    fun scannerIgnoresLogCallsStructuredDomainMessagesAndPredicates() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            import android.util.Log
            class CleanScreen {
                fun structuredDomainErrors(activeError: RecoveryError, evalError: MathEvalError?): String {
                    val err = activeError
                    val domainText = err.message
                    val mathText = evalError?.let { error -> error.message }.orEmpty()
                    return domainText + mathText
                }
                fun loggingAndPredicates(ctx: Context, disconnectedMsg: String): String {
                    return try {
                        riskyOp()
                    } catch (e: Exception) {
                        val _ = Log.w("CleanScreen", "Failed (${'$'}{e::class.simpleName} / ${'$'}{e::class.java.simpleName}): ${'$'}{e.message}", e)
                        if (e.message == disconnectedMsg || e.message?.contains("offline") == true) {
                            disconnectedMsg
                        } else {
                            e.toUserFacingError(ctx)
                        }
                    }
                }
            }
            """.trimIndent()

        val violations = UiErrorMappingScanner.scanSource("CleanScreen.kt", sample)
        assertTrue("Expected zero violations for clean UI code, got: $violations", violations.isEmpty())
    }

    @Test
    fun scannerRejectsStaleAllowlistEntryWhenFileBecomesClean() {
        val tempDir = File.createTempFile("ui_error_guardrail_", "")
        assertTrue(tempDir.delete())
        assertTrue(tempDir.mkdirs())
        try {
            File(tempDir, "AlreadyCleanScreen.kt").writeText(
                """
                package app.linkpoint.viewer.ui
                fun clean(ctx: Context) {
                    try { work() } catch (e: Exception) { e.toUserFacingError(ctx) }
                }
                """.trimIndent(),
            )
            val report = UiErrorMappingScanner.scanDirectory(
                uiDir = tempDir,
                allowlist = mapOf("AlreadyCleanScreen.kt" to 1),
            )
            assertFalse(report.isClean)
            assertEquals(mapOf("AlreadyCleanScreen.kt" to (0 to 1)), report.staleAllowlistEntries)
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }
}
