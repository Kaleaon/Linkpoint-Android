package app.linkpoint.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class UiSourceRootManifestTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun loadsCanonicalUiSourceRootsAndDerivesParentMainKotlinRoots() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val relPaths = UiSourceRootManifest.loadUiKotlinSourceRootRelPaths(repoRoot)
        assertTrue(
            "Expected app UI root in manifest, got: $relPaths",
            "app/src/main/kotlin/app/linkpoint/viewer/ui" in relPaths,
        )
        assertTrue(
            "Expected extracted Compose UI module roots in manifest, got: $relPaths",
            relPaths.containsAll(
                listOf(
                    "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui",
                    "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui",
                    "feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui",
                    "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui",
                    "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui",
                    "feature-social/src/main/kotlin/app/linkpoint/viewer/ui",
                    "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui",
                    "viewer-theme/src/main/kotlin/app/linkpoint/viewer/ui",
                ),
            ),
        )

        val uiDirs = UiSourceRootManifest.resolveUiDirs(repoRoot)
        assertEquals(relPaths.size, uiDirs.size)
        assertTrue(uiDirs.all { it.isDirectory })

        val mainRoots = UiSourceRootManifest.resolveMainKotlinRoots(repoRoot)
        assertEquals(relPaths.size, mainRoots.size)
        assertTrue(mainRoots.all { it.isDirectory && it.invariantSeparatorsPath.endsWith("/src/main/kotlin") })

        assertNotNull(
            "Expected extracted DesktopChromeControls.kt to resolve via manifest",
            UiSourceRootManifest.findUiFile("components/DesktopChromeControls.kt", repoRoot),
        )
        assertNotNull(
            "Expected extracted BuildStudioUvCanvas.kt to resolve via parent main Kotlin roots",
            UiSourceRootManifest.findMainKotlinFile("app/linkpoint/viewer/ui/BuildStudioUvCanvas.kt", repoRoot),
        )
    }

    @Test
    fun viewerUiRootsExcludeWearWhileFullUiRootsRetainWear() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val allRelPaths = UiSourceRootManifest.loadUiKotlinSourceRootRelPaths(repoRoot)
        val viewerRelPaths = UiSourceRootManifest.loadViewerUiKotlinSourceRootRelPaths(repoRoot)

        assertTrue(
            "Expected full ui_kotlin_source_roots to retain Wear UI root for token guardrails, got: $allRelPaths",
            UiSourceRootManifest.WEAR_UI_SOURCE_ROOT_REL_PATH in allRelPaths,
        )
        assertTrue(
            "Expected viewer UI source roots to exclude Wear UI root, got: $viewerRelPaths",
            UiSourceRootManifest.WEAR_UI_SOURCE_ROOT_REL_PATH !in viewerRelPaths,
        )
        assertTrue(
            "Expected viewer UI source roots to include app UI root, got: $viewerRelPaths",
            "app/src/main/kotlin/app/linkpoint/viewer/ui" in viewerRelPaths,
        )

        val wearDirCanonical = File(repoRoot, UiSourceRootManifest.WEAR_UI_SOURCE_ROOT_REL_PATH).canonicalPath
        val viewerDirs = UiSourceRootManifest.resolveViewerUiDirs(repoRoot)
        assertEquals(viewerRelPaths.size, viewerDirs.size)
        assertTrue(
            "Expected resolveViewerUiDirs() to exclude Wear UI directory",
            viewerDirs.none { it.canonicalPath == wearDirCanonical },
        )
    }

    @Test
    fun failsLoudlyWhenManifestReferencesMissingDirectory() {
        val tempRepo = File.createTempFile("ui_manifest_test_", "")
        assertTrue(tempRepo.delete())
        assertTrue(tempRepo.mkdirs())
        try {
            val manifest = File(tempRepo, UiSourceRootManifest.MANIFEST_REL_PATH)
            assertTrue(requireNotNull(manifest.parentFile).mkdirs())
            manifest.writeText(
                """
                {
                  "schema_version": 1,
                  "ui_kotlin_source_roots": [
                    "missing-module/src/main/kotlin/app/linkpoint/viewer/ui"
                  ]
                }
                """.trimIndent(),
            )
            var threw = false
            try {
                val _ = UiSourceRootManifest.resolveUiDirs(tempRepo)
            } catch (e: IllegalStateException) {
                threw = e.message?.contains("missing-module") == true
            }
            assertTrue("Expected IllegalStateException for missing manifest UI directory", threw)
        } finally {
            val _ = tempRepo.deleteRecursively()
        }
    }

    @Test
    fun multiRootCoreScannersDetectViolationsInExtractedModuleRoots() {
        val tempRoot = File.createTempFile("multi_root_scanners_", "")
        assertTrue(tempRoot.delete())
        assertTrue(tempRoot.mkdirs())
        try {
            val appUi = File(tempRoot, "app/src/main/kotlin/app/linkpoint/viewer/ui").apply { assertTrue(mkdirs()) }
            val extractedUi = File(tempRoot, "feature-extracted/src/main/kotlin/app/linkpoint/viewer/ui").apply { assertTrue(mkdirs()) }

            File(appUi, "CleanScreen.kt").writeText("package app.linkpoint.viewer.ui\nfun CleanScreen() {}\n")
            File(extractedUi, "ExtractedViolations.kt").writeText(
                """
                package app.linkpoint.viewer.ui
                import androidx.compose.foundation.clickable
                import androidx.compose.material3.Text
                import androidx.compose.ui.Modifier
                fun ExtractedViolations(e: Throwable) {
                    val msg = e.message
                    Text(
                        text = msg ?: "",
                        color = cs.onSurface.copy(alpha = 0.6f),
                        modifier = Modifier.clickable { }.audioCombinedClickable(onClick = { }),
                    )
                }
                """.trimIndent(),
            )

            val alphaViolations = ActiveForegroundAlphaScanner.scanDirectories(listOf(appUi, extractedUi))
            assertTrue(
                "Expected ActiveForegroundAlphaScanner to flag extracted root violation, got: $alphaViolations",
                alphaViolations.any { it.filePath.endsWith("ExtractedViolations.kt") },
            )

            val clickableViolations = ClickableSemanticsScanner.scanDirectories(listOf(appUi, extractedUi))
            assertTrue(
                "Expected ClickableSemanticsScanner to flag extracted root violation, got: $clickableViolations",
                clickableViolations.any { it.filePath.endsWith("ExtractedViolations.kt") },
            )

            val errorMappingReport = UiErrorMappingScanner.scanDirectories(
                uiDirs = listOf(appUi, extractedUi),
                allowlist = emptyMap(),
            )
            assertTrue(
                "Expected UiErrorMappingScanner to flag extracted root violation, got: $errorMappingReport",
                errorMappingReport.unallowlistedRawMessageViolations.any { it.filePath.endsWith("ExtractedViolations.kt") },
            )

            val audioViolations = UiInteractionAudioScanner.scanDirectories(listOf(appUi, extractedUi))
            assertTrue(
                "Expected UiInteractionAudioScanner to flag extracted root violation with module-qualified path, got: $audioViolations",
                audioViolations.any { it.filePath == "feature-extracted:ExtractedViolations.kt" },
            )
            val missingPrimitives = UiInteractionAudioScanner.findMissingAllowedAudioPrimitiveFiles(listOf(appUi, extractedUi))
            assertEquals(
                UiInteractionAudioScanner.ALLOWED_AUDIO_PRIMITIVE_FILES.sorted(),
                missingPrimitives,
            )
            assertEquals(
                missingPrimitives,
                audioViolations
                    .filter { it.modifierName == UiInteractionAudioScanner.STALE_ALLOWLIST_VIOLATION }
                    .map { it.filePath },
            )
        } finally {
            val _ = tempRoot.deleteRecursively()
        }
    }

    @Test
    fun fixedHeightTopAppBarScannerPassesAcrossAllManifestRoots() {
        val violations = FixedHeightTopAppBarScanner.scanDirectories()
        assertTrue(
            "FixedHeightTopAppBarScanner violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun frostedCalibrationScannerPassesAcrossAllManifestRoots() {
        val violations = FrostedCalibrationScanner.scanUncalibratedLiquidGlassDirectories()
        assertTrue(
            "FrostedCalibrationScanner uncalibrated violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun safAndPhotoPickerLaunchScannerPassesAcrossAllManifestRoots() {
        val violations = SafAndPhotoPickerLaunchScanner.scanDirectories()
        assertTrue(
            "SafAndPhotoPickerLaunchScanner violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun safOutputStreamScannerPassesAcrossAllManifestRoots() {
        val violations = SafOutputStreamScanner.scanDirectories()
        assertTrue(
            "SafOutputStreamScanner violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun viewportOverlayRoleScannerPassesAcrossAllManifestRoots() {
        val violations = ViewportOverlayRoleScanner.scanDirectories()
        assertTrue(
            "ViewportOverlayRoleScanner violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
        val hudOverlayViolations = ViewportOverlayRoleScanner.scanDirectoriesForHudOverlaySurfaceViolations()
        assertTrue(
            "ViewportOverlayRoleScanner hudOverlaySurface violations:\n${hudOverlayViolations.joinToString("\n")}",
            hudOverlayViolations.isEmpty(),
        )
        val outerColorViolations = ViewportOverlayRoleScanner.scanDirectoriesForOuterColorCaptures()
        assertTrue(
            "ViewportOverlayRoleScanner outer color capture violations:\n${outerColorViolations.joinToString("\n")}",
            outerColorViolations.isEmpty(),
        )
    }
}
