package app.linkpoint.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files

class EmbeddedOverlayScannerTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun detectsThemedAlertDialogAndAlertDialogInvocations() {
        val source = """
            package app.linkpoint.viewer.ui

            // @Composable fun CommentedAlert() { ThemedAlertDialog(onDismissRequest = {}) {} }
            private const val DOC = "AlertDialog(onDismissRequest = {})"

            @Composable
            internal fun SampleThemedAlertHost() {
                ThemedAlertDialog(
                    onDismissRequest = {},
                    confirmButton = {},
                )
            }

            @Composable
            private fun SampleMaterialAlertHost() {
                AlertDialog(
                    onDismissRequest = {},
                    confirmButton = {},
                )
            }
        """.trimIndent()

        val discovered = EmbeddedOverlayScanner.scanSource("SampleAlertsUi.kt", source)
        assertEquals(
            listOf(
                "SampleAlertsUi.kt#SampleThemedAlertHost",
                "SampleAlertsUi.kt#SampleMaterialAlertHost",
            ),
            discovered.map { it.key },
        )
        assertTrue(
            "Expected ThemedAlertDialog match reason",
            "ThemedAlertDialog" in discovered[0].matchReasons,
        )
        assertTrue(
            "Expected AlertDialog match reason",
            "AlertDialog" in discovered[1].matchReasons,
        )
    }

    @Test
    fun detectsThemedModalDialogDialogAndBasicAlertDialogInvocations() {
        val source = """
            package app.linkpoint.viewer.ui

            // @Composable fun CommentedModal() { ThemedModalDialog(onDismissRequest = {}) {} }
            private const val DOC = "Dialog(onDismissRequest = {}) BasicAlertDialog(onDismissRequest = {})"

            @Composable
            internal fun SampleThemedModalHost() {
                ThemedModalDialog(onDismissRequest = {}) {}
            }

            @Composable
            private fun SampleComposeDialogHost() {
                Dialog(onDismissRequest = {}) {}
            }

            @Composable
            internal fun SampleBasicAlertHost() {
                BasicAlertDialog(onDismissRequest = {}) {}
            }
        """.trimIndent()

        val discovered = EmbeddedOverlayScanner.scanSource("SampleModalsUi.kt", source)
        assertEquals(
            listOf(
                "SampleModalsUi.kt#SampleThemedModalHost",
                "SampleModalsUi.kt#SampleComposeDialogHost",
                "SampleModalsUi.kt#SampleBasicAlertHost",
            ),
            discovered.map { it.key },
        )
        assertTrue(
            "Expected ThemedModalDialog match reason",
            "ThemedModalDialog" in discovered[0].matchReasons,
        )
        assertTrue(
            "Expected Dialog match reason",
            "Dialog" in discovered[1].matchReasons,
        )
        assertTrue(
            "Expected BasicAlertDialog match reason",
            "BasicAlertDialog" in discovered[2].matchReasons,
        )
    }

    @Test
    fun detectsReceiverTypeAndInlineComposableDeclarations() {
        val source = """
            package app.linkpoint.viewer.ui

            @Composable
            internal fun WorldScreenState.WorldExtraDrawer() {
                ThemedBottomSheet(onDismissRequest = {}) {}
            }

            @Composable
            private fun RowScope.InlineRowAlertHost() {
                ThemedAlertDialog(onDismissRequest = {}, confirmButton = {})
            }

            @Composable
            internal inline fun <T> GenericInlineModal(items: List<T>) {
                ThemedDialog(onDismissRequest = {}) {}
            }

            @Composable
            inline fun ColumnScope.InlineReceiverConfirmHost() {
                ConfirmDestructiveDialog(onDismissRequest = {}) {}
            }
        """.trimIndent()

        val discovered = EmbeddedOverlayScanner.scanSource("SampleReceiversUi.kt", source)
        assertEquals(
            listOf(
                "SampleReceiversUi.kt#WorldExtraDrawer",
                "SampleReceiversUi.kt#InlineRowAlertHost",
                "SampleReceiversUi.kt#GenericInlineModal",
                "SampleReceiversUi.kt#InlineReceiverConfirmHost",
            ),
            discovered.map { it.key },
        )
    }

    @Test
    fun scansSingularOverlayFilesForSecondaryModals() {
        val tempRoot = Files.createTempDirectory("singular-overlay-scanner-test").toFile()
        try {
            File(tempRoot, "SampleFeatureSheet.kt").writeText(
                """
                package app.linkpoint.viewer.ui

                @Composable
                fun SampleFeatureSheet() {
                    ThemedBottomSheet(onDismissRequest = {}) {}
                }

                @Composable
                private fun SampleFeatureFeeDialog() {
                    ThemedAlertDialog(onDismissRequest = {}, confirmButton = {})
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )
            File(tempRoot, "SampleHudOverlay.kt").writeText(
                """
                package app.linkpoint.viewer.ui

                @Composable
                internal fun SampleHudOverlay() {
                    // HUD overlay content
                }

                @Composable
                internal fun SampleHudMacroDialog() {
                    ThemedAlertDialog(onDismissRequest = {}, confirmButton = {})
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )

            val discovered = EmbeddedOverlayScanner.scanDirectory(
                uiRoot = tempRoot,
                fileSuffixes = EmbeddedOverlayScanner.SINGULAR_OVERLAY_FILE_SUFFIXES,
            )
            assertEquals(
                listOf(
                    "SampleFeatureSheet.kt#SampleFeatureSheet",
                    "SampleFeatureSheet.kt#SampleFeatureFeeDialog",
                    "SampleHudOverlay.kt#SampleHudMacroDialog",
                ),
                discovered.map { it.key },
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
