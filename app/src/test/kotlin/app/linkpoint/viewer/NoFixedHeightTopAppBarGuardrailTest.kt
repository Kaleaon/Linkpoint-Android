package app.linkpoint.viewer

import app.linkpoint.core.FixedHeightTopAppBarScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CI static guardrail preventing `:app` production code from introducing bare Material 3
 * `TopAppBar(` calls, which lock height to 64dp and clip stacked subtitles at 2.0x font scale.
 */
class NoFixedHeightTopAppBarGuardrailTest {

    @Test
    fun noBareTopAppBarCallsInAppMain() {
        val mainRoots = FixedHeightTopAppBarScanner.resolveMainKotlinRoots()
        val violations = FixedHeightTopAppBarScanner.scanDirectories(mainRoots)

        assertTrue(
            "Bare TopAppBar( calls found in manifest src/main/kotlin/ roots. " +
                "Use adaptive ShellHeaderRow instead so headers grow at 2.0x font scale:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerRejectsBareTopAppBarAndAllowsAdaptiveShellHeaderRowCommentsAndStrings() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            class SampleShell {
                fun badHeader() {
                    TopAppBar(
                        title = { Text("Title") },
                    )
                }
                fun badFullyQualifiedHeader() {
                    androidx.compose.material3.TopAppBar(title = { Text("Title") })
                }
                fun goodHeader() {
                    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
                    ShellHeaderRow(state = state)
                    // TopAppBar(title = { Text("Commented") })
                    val docs = "TopAppBar(title = {})"
                }
            }
            """.trimIndent()

        val violations = FixedHeightTopAppBarScanner.scanSource("SampleShell.kt", sample)
        assertEquals(2, violations.size)
        assertEquals(4, violations[0].lineNumber)
        assertEquals(9, violations[1].lineNumber)
    }
}
