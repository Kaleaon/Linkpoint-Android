package app.linkpoint.viewer.ui

import app.linkpoint.viewer.NonScrollableDialogAspectRatioGuardrailScanner
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fast JVM static CI guardrail enforcing that [ThemedDialog] calls with `scrollableBody = false`
 * never wrap an unbounded `.aspectRatio(...)` view without a `BoxWithConstraints` bound or an
 * explicit height constraint.
 */
class NonScrollableDialogAspectRatioGuardrailTest {

    @Test
    fun repositoryMeetsNonScrollableDialogAspectRatioGuardrail() {
        val report = NonScrollableDialogAspectRatioGuardrailScanner.scanRepository()
        assertTrue(report.formatFailures(), report.isClean)
    }

    @Test
    fun scannerFlagsUnboundedAspectRatioInNonScrollableThemedDialog() {
        val source =
            """
            @Composable
            fun BadVideoDialog(onDismiss: () -> Unit) {
                ThemedDialog(
                    title = "Video",
                    onDismissRequest = onDismiss,
                    scrollableBody = false,
                    maxWidth = 640.dp,
                ) {
                    AndroidView(
                        factory = { it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f),
                    )
                }
            }
            """.trimIndent()

        val violations = NonScrollableDialogAspectRatioGuardrailScanner.scanUiSource("BadVideoDialog.kt", source)
        assertFalse("Expected unbounded aspectRatio inside non-scrollable ThemedDialog to fail", violations.isEmpty())
    }

    @Test
    fun scannerAcceptsBoxWithConstraintsBoundedAspectRatioInNonScrollableThemedDialog() {
        val source =
            """
            @Composable
            fun GoodVideoDialog(onDismiss: () -> Unit) {
                ThemedDialog(
                    title = "Video",
                    onDismissRequest = onDismiss,
                    scrollableBody = false,
                    maxWidth = 640.dp,
                ) {
                    BoxWithConstraints(
                        modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                        contentAlignment = Alignment.Center,
                    ) {
                        val boundedWidth = minOf(maxWidth, maxHeight * (16f / 9f))
                        AndroidView(
                            factory = { it },
                            modifier = Modifier
                                .width(boundedWidth)
                                .aspectRatio(16f / 9f),
                        )
                    }
                }
            }
            """.trimIndent()

        val violations = NonScrollableDialogAspectRatioGuardrailScanner.scanUiSource("GoodVideoDialog.kt", source)
        assertTrue("Expected BoxWithConstraints-bounded aspectRatio to pass, got: $violations", violations.isEmpty())
    }

    @Test
    fun scannerAcceptsHeightConstrainedAspectRatioInNonScrollableThemedDialog() {
        val source =
            """
            @Composable
            fun GoodConstrainedDialog(onDismiss: () -> Unit) {
                ThemedDialog(
                    title = "Preview",
                    onDismissRequest = onDismiss,
                    scrollableBody = false,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 200.dp)
                            .aspectRatio(16f / 9f),
                    )
                }
            }
            """.trimIndent()

        val violations = NonScrollableDialogAspectRatioGuardrailScanner.scanUiSource("GoodConstrainedDialog.kt", source)
        assertTrue("Expected heightIn-constrained aspectRatio to pass, got: $violations", violations.isEmpty())
    }

    @Test
    fun scannerIgnoresScrollableThemedDialogWithAspectRatio() {
        val source =
            """
            @Composable
            fun ScrollablePreviewDialog(onDismiss: () -> Unit) {
                ThemedDialog(
                    title = "Scrollable",
                    onDismissRequest = onDismiss,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f),
                    )
                }
            }
            """.trimIndent()

        val violations = NonScrollableDialogAspectRatioGuardrailScanner.scanUiSource("ScrollablePreviewDialog.kt", source)
        assertTrue("Expected scrollable ThemedDialog to pass, got: $violations", violations.isEmpty())
    }

    @Test
    fun scannerFlagsUnboundedAspectRatioInScrollableThemedModalDialog() {
        val source =
            """
            @Composable
            fun BadModalPreview(onDismiss: () -> Unit) {
                ThemedModalDialog(
                    onDismissRequest = onDismiss,
                    maxWidth = 560.dp,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(4f / 5f),
                        )
                    }
                }
            }
            """.trimIndent()

        val violations = NonScrollableDialogAspectRatioGuardrailScanner.scanUiSource("BadModalPreview.kt", source)
        assertFalse("Expected unbounded aspectRatio inside ThemedModalDialog to fail", violations.isEmpty())
    }

    @Test
    fun scannerFlagsUnboundedAspectRatioInSameFileHelperCalledFromThemedModalDialog() {
        val source =
            """
            @Composable
            fun BadHelperModalDialog(onDismiss: () -> Unit) {
                ThemedModalDialog(
                    onDismissRequest = onDismiss,
                    maxWidth = 560.dp,
                ) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        PreviewViewport()
                    }
                }
            }

            @Composable
            private fun PreviewViewport() {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 10f),
                )
            }
            """.trimIndent()

        val violations = NonScrollableDialogAspectRatioGuardrailScanner.scanUiSource("BadHelperModalDialog.kt", source)
        assertFalse(
            "Expected unbounded aspectRatio in same-file helper called from ThemedModalDialog to fail",
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerAcceptsViewportBoundedPreviewContainerInThemedModalDialog() {
        val source =
            """
            @Composable
            fun GoodModalPreview(onDismiss: () -> Unit) {
                ThemedModalDialog(
                    onDismissRequest = onDismiss,
                    maxWidth = 560.dp,
                ) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        GoodPreviewCard()
                    }
                }
            }

            @Composable
            private fun GoodPreviewCard() {
                ViewportBoundedPreviewContainer(
                    aspectRatio = 4f / 5f,
                    compactHeightFraction = 0.55f,
                    minHeight = 140.dp,
                ) {
                    Box(modifier = Modifier.fillMaxSize())
                }
            }
            """.trimIndent()

        val violations = NonScrollableDialogAspectRatioGuardrailScanner.scanUiSource("GoodModalPreview.kt", source)
        assertTrue(
            "Expected ViewportBoundedPreviewContainer in ThemedModalDialog to pass, got: $violations",
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerFlagsStaleAllowlistEntry() {
        val source =
            """
            @Composable
            fun FixedDialog(onDismiss: () -> Unit) {
                ThemedDialog(
                    title = "Fixed",
                    onDismissRequest = onDismiss,
                    scrollableBody = false,
                ) {
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        Box(modifier = Modifier.width(maxWidth).aspectRatio(16f / 9f))
                    }
                }
            }
            """.trimIndent()

        val report = NonScrollableDialogAspectRatioGuardrailScanner.scanSources(
            fileSources = mapOf("FixedDialog.kt" to source),
            allowlist = setOf("FixedDialog.kt"),
        )
        assertFalse("Expected stale allowlist entry to fail", report.isClean)
        assertTrue(
            "Expected stale allowlist message, got: ${report.violations}",
            report.violations.any { it.contains("stale non-scrollable dialog aspectRatio allowlist entry") },
        )
    }

    @Test
    fun scannerRejectsStaleExcludedInfraFileMissingOnDisk() {
        val report = NonScrollableDialogAspectRatioGuardrailScanner.scanRepository(
            excludedInfraFiles = NonScrollableDialogAspectRatioGuardrailScanner.EXCLUDED_INFRA_FILES +
                "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/NonExistentDialogInfra.kt",
        )
        assertFalse("Expected missing EXCLUDED_INFRA_FILES entry to fail scan", report.isClean)
        assertTrue(
            "Expected stale EXCLUDED_INFRA_FILES message, got: ${report.violations}",
            report.violations.any {
                it.contains("NonExistentDialogInfra.kt") && it.contains("stale EXCLUDED_INFRA_FILES entry")
            },
        )
    }
}
