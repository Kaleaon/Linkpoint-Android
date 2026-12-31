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
        val uiDirs = UiErrorMappingScanner.resolveUiDirs()
        val report = UiErrorMappingScanner.scanDirectories(uiDirs)
        assertTrue(report.formatFailures(), report.isClean)
    }

    @Test
    fun viewerControllersHaveNoClassSimpleNameOrUnallowlistedRawThrowableMessageLeaks() {
        val controllerFiles = UiErrorMappingScanner.resolveViewerControllerFiles()
        assertTrue(
            "Expected OfflineBuildStudioController.kt to be included in viewer controller scan",
            controllerFiles.any { (name, _) -> name == "OfflineBuildStudioController.kt" },
        )
        assertFalse(
            "OfflineBuildStudioController.kt must not be in LEGACY_CONTROLLER_RAW_MESSAGE_ALLOWLIST",
            "OfflineBuildStudioController.kt" in UiErrorMappingScanner.LEGACY_CONTROLLER_RAW_MESSAGE_ALLOWLIST,
        )
        val report = UiErrorMappingScanner.scanViewerControllers(controllerFiles)
        assertTrue(report.formatFailures(), report.isClean)
    }

    @Test
    fun migratedHighTrafficAndSimpleNameFilesAreAbsentFromLegacyAllowlist() {
        val migratedFiles = setOf(
            "AppearancePicker.kt",
            "AssetUploadBulkQueue.kt",
            "AutoReplaceSettingsScreen.kt",
            "BackupRestoreResetSection.kt",
            "BuildStudioMediaSection.kt",
            "BuildStudioPbrSection.kt",
            "BuildStudioScriptRecompileSheet.kt",
            "BuildStudioSheet.kt",
            "CockpitDragAndDrop.kt",
            "EepCameraLightingCaptureDialog.kt",
            "GestureEditorDialog.kt",
            "InventoryLinkManagerSheet.kt",
            "InventorySharePickerSheet.kt",
            "LslScriptEditorDialog.kt",
            "LslScriptEditorPanels.kt",
            "LslScriptEditorStateEffects.kt",
            "PlanetScreen.kt",
            "ShapeXmlImportPreviewSheet.kt",
            "WorldAoDrawer.kt",
            "DestinationScreens.kt",
            "TransactionsComponents.kt",
            "GridConsoleScreen.kt",
            "OfflineGridScreen.kt",
            "MeshUploadDialog.kt",
            "MeshUploadImageIngestion.kt",
            "BuildStudioContentsTab.kt",
            "SnapshotPreviewSheet.kt",
            "SnapshotPreviewSections.kt",
            "SnapshotPreviewMediaSupport.kt",
            "GroupAdminPanels.kt",
            "GroupRoleAndBanDialogs.kt",
            "GroupSettingsDialogs.kt",
            "CameraTextureCaptureDialog.kt",
            "BomLayerManagerTab.kt",
            "ProfileExtrasDialog.kt",
            "ProfileExtrasCoreTabs.kt",
            "ProfileExtrasPicksAndClassifiedsTabs.kt",
            "ProfileExtrasActionsAndPortrait.kt",
            "ProfileExtrasSupport.kt",
            "ProfileScreen.kt",
            "EepEditorDialog.kt",
            "GesturesScreen.kt",
            "WorldGesturesSheet.kt",
            "LandExperiencesPanel.kt",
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
                fun badJavaSimpleName(): String {
                    return try {
                        riskyOp()
                    } catch (e: Exception) {
                        e::class.java.simpleName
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
            }
            """.trimIndent()

        val violations = UiErrorMappingScanner.scanSource("SampleScreen.kt", sample)
        val simpleNameViolations = violations.filter { it.kind == ViolationKind.CLASS_SIMPLE_NAME }
        val rawMessageViolations = violations.filter { it.kind == ViolationKind.RAW_THROWABLE_MESSAGE }

        assertEquals(listOf(8, 15), simpleNameViolations.map { it.lineNumber })
        assertEquals(listOf(8, 21, 25), rawMessageViolations.map { it.lineNumber })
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
                        val _ = Log.w(
                            "CleanScreen",
                            "Failed (${'$'}{e::class.java.simpleName}): ${'$'}{e.message}",
                            e,
                        )
                        bugReporter.recordBreadcrumb(
                            "clean",
                            "Diagnostic breadcrumb: ${'$'}{e.message ?: e::class.simpleName}",
                        )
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
