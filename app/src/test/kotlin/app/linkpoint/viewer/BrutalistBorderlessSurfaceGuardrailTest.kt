package app.linkpoint.viewer

import app.linkpoint.core.BrutalistBorderlessSurfaceScanner
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * CI static guardrail ensuring `ThemedSurface(..., useDefaultBorder = false)` calls across
 * `viewer-ui-components` and `app` explicitly declare `allowBorderlessInBrutalist` or supply a
 * verified non-null `border`, preventing unintended four-sided 1dp box borders and double hairlines
 * in Brutalist mode.
 */
class BrutalistBorderlessSurfaceGuardrailTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun noUnoptedBorderlessThemedSurfaceCallsInViewerUiComponents() {
        val violations = BrutalistBorderlessSurfaceScanner.scanViewerUiComponents()

        assertTrue(
            "Unopted ThemedSurface(..., useDefaultBorder = false) calls found in viewer-ui-components/src/main/kotlin. " +
                "Pass allowBorderlessInBrutalist explicitly or supply a non-null border:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun noNewUnoptedBorderlessThemedSurfaceCallsInAppMain() {
        val violations = BrutalistBorderlessSurfaceScanner.scanAppMain()

        assertTrue(
            "New unopted ThemedSurface(..., useDefaultBorder = false) calls found in app/src/main/kotlin. " +
                "Pass allowBorderlessInBrutalist explicitly or supply a non-null border:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerRejectsMissingAllowBorderlessAndAllowsOptedOutNonNullBordersCommentsAndStrings() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            @Composable
            fun BadOmittedBorderSurface() {
                ThemedSurface(
                    containerColor = Color.Transparent,
                    useDefaultBorder = false,
                ) {
                    Text("Missing Brutalist opt-out")
                }
            }
            @Composable
            fun BadExplicitNullBorderSurface() {
                ThemedSurface(
                    containerColor = Color.Transparent,
                    border = null,
                    useDefaultBorder = false,
                ) {
                    Text("Explicit null border without Brutalist opt-out")
                }
            }
            @Composable
            fun GoodOptedOutSurface(isIdleTransparent: Boolean) {
                ThemedSurface(
                    containerColor = Color.Transparent,
                    useDefaultBorder = false,
                    allowBorderlessInBrutalist = true,
                ) {
                    Text("Borderless in Brutalist")
                }
                ThemedSurface(
                    containerColor = Color.Transparent,
                    border = null,
                    useDefaultBorder = false,
                    allowBorderlessInBrutalist = isIdleTransparent,
                ) {
                    Text("Conditional Brutalist opt-out")
                }
                ThemedSurface(
                    containerColor = MaterialTheme.colorScheme.surface,
                    useDefaultBorder = false,
                    allowBorderlessInBrutalist = false,
                ) {
                    Text("Intentional Brutalist forced border")
                }
            }
            @Composable
            fun GoodExplicitBorderSurface(customBorder: BorderStroke) {
                ThemedSurface(
                    containerColor = MaterialTheme.colorScheme.surface,
                    border = customBorder,
                    useDefaultBorder = false,
                ) {
                    Text("Verified non-null border")
                }
                ThemedSurface(
                    containerColor = MaterialTheme.colorScheme.surface,
                    borderColor = MaterialTheme.colorScheme.outline,
                    useDefaultBorder = false,
                ) {
                    Text("Verified non-null borderColor")
                }
                ThemedSurface(
                    containerColor = MaterialTheme.colorScheme.surface,
                ) {
                    Text("Default border kept enabled")
                }
            }
            @Composable
            fun CommentsAndStringsOnly() {
                // ThemedSurface(useDefaultBorder = false) {}
                /* ThemedSurface(border = null, useDefaultBorder = false) {} */
                val docs = "ThemedSurface(useDefaultBorder = false) {}"
            }
            """.trimIndent()

        val violations = BrutalistBorderlessSurfaceScanner.scanSource("SampleChrome.kt", sample)
        assertEquals(
            "Expected exactly 2 violations (omitted border and explicit null border), got:\n${violations.joinToString("\n")}",
            2,
            violations.size,
        )
        assertEquals(4, violations[0].lineNumber)
        assertEquals(13, violations[1].lineNumber)
    }
}
