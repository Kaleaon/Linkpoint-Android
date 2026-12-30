package app.linkpoint.viewer

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.UiSourceRootManifest
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class WorldUiGuardrailScannersManifestTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun flowActionRowLabelStarvationScannerPassesAcrossAllManifestRoots() {
        val report = FlowActionRowLabelStarvationGuardrailScanner.scanRepository()
        assertTrue(report.formatFailures(), report.isClean)
    }

    @Test
    fun nonScrollableDialogAspectRatioScannerPassesAcrossAllManifestRoots() {
        val report = NonScrollableDialogAspectRatioGuardrailScanner.scanRepository()
        assertTrue(report.formatFailures(), report.isClean)
    }

    @Test
    fun worldScannersDetectViolationsInExtractedManifestUiRoots() {
        val tempRepo = File.createTempFile("world_manifest_scanners_", "")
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
                    "app/src/main/kotlin/app/linkpoint/viewer/ui",
                    "feature-extracted/src/main/kotlin/app/linkpoint/viewer/ui"
                  ]
                }
                """.trimIndent(),
            )
            val appUi = File(tempRepo, "app/src/main/kotlin/app/linkpoint/viewer/ui").apply { assertTrue(mkdirs()) }
            val extractedUi = File(tempRepo, "feature-extracted/src/main/kotlin/app/linkpoint/viewer/ui").apply { assertTrue(mkdirs()) }

            File(appUi, "CleanAppScreen.kt").writeText("package app.linkpoint.viewer.ui\nfun CleanAppScreen() {}\n")
            File(extractedUi, "ExtractedSheetViolations.kt").writeText(
                """
                package app.linkpoint.viewer.ui
                @Composable
                fun ExtractedSheetViolations(wide: Boolean) {
                    ThemedBottomSheet(onDismissRequest = {}) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            Text("nested scroll")
                        }
                        ResponsiveLazyColumn(modifier = Modifier.heightIn(max = 400.dp)) {
                        }
                    }
                    if (wide) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {}
                    } else {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {}
                    }
                }
                """.trimIndent(),
            )

            val compactChrome = CompactChromeLazyScrollGuardrailScanner.scanRepository(tempRepo)
            assertTrue(
                "Expected CompactChromeLazyScrollGuardrailScanner to flag extracted root, got: ${compactChrome.violations}",
                compactChrome.violations.any { it.contains("ExtractedSheetViolations.kt") },
            )

            val tabletAdaptive = TabletAdaptiveSizingGuardrailScanner.scanRepository(tempRepo)
            assertTrue(
                "Expected TabletAdaptiveSizingGuardrailScanner to flag extracted root, got: ${tabletAdaptive.violations}",
                tabletAdaptive.violations.any { it.contains("ExtractedSheetViolations.kt") },
            )

            val responsiveTwoPane = ResponsiveTwoPaneMovableScanner.scanRepository(tempRepo)
            assertTrue(
                "Expected ResponsiveTwoPaneMovableScanner to flag extracted root, got: ${responsiveTwoPane.violations}",
                responsiveTwoPane.violations.any { it.contains("ExtractedSheetViolations.kt") },
            )
        } finally {
            val _ = tempRepo.deleteRecursively()
        }
    }
}
