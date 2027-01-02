package app.linkpoint.viewer.ui.components

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ThemedTextFieldErrorMessageScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * CI static guardrail preventing production code from calling `ThemedTextField(...)` with
 * `isError =` without supplying programmatic error semantics via `errorMessage =` or
 * `linkpointFieldError`.
 */
class ThemedTextFieldErrorMessageGuardrailTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun noThemedTextFieldIsErrorWithoutErrorMessageInMainSources() {
        val mainRoots = ThemedTextFieldErrorMessageScanner.resolveMainKotlinRoots()
        val violations = ThemedTextFieldErrorMessageScanner.scanDirectories(mainRoots)

        assertTrue(
            "ThemedTextField calls passing isError = without errorMessage = or linkpointFieldError " +
                "were found in src/main/kotlin/ roots. Pass a localized errorMessage so TalkBack " +
                "exposes SemanticsProperties.Error and live-region announcements:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerFlagsIsErrorWithoutErrorMessageAndAllowsCompliantCallsCommentsAndStrings() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            class SampleForm {
                fun badField(hasErr: Boolean) {
                    ThemedTextField(
                        value = "",
                        onValueChange = {},
                        isError = hasErr,
                    )
                }
                fun badNestedParenField(hasErr: Boolean) {
                    ThemedTextField(
                        value = "",
                        onValueChange = { doSomething(it) },
                        label = { Text("Name") },
                        isError = hasErr,
                    )
                }
                fun goodWithErrorMessage(hasErr: Boolean, msg: String) {
                    ThemedTextField(
                        value = "",
                        onValueChange = {},
                        isError = hasErr,
                        errorMessage = msg.takeIf { hasErr },
                    )
                }
                fun goodWithFieldErrorModifier(hasErr: Boolean, msg: String?) {
                    ThemedTextField(
                        value = "",
                        onValueChange = {},
                        isError = hasErr,
                        modifier = Modifier.linkpointFieldError(msg),
                    )
                }
                fun goodWithoutError() {
                    ThemedTextField(
                        value = "",
                        onValueChange = {},
                    )
                    // ThemedTextField(value = "", onValueChange = {}, isError = true)
                    val docs = "ThemedTextField(value = \"\", onValueChange = {}, isError = true)"
                }
            }
            """.trimIndent()

        val violations = ThemedTextFieldErrorMessageScanner.scanSource("SampleForm.kt", sample)
        assertEquals(2, violations.size)
        assertEquals(4, violations[0].lineNumber)
        assertEquals(11, violations[1].lineNumber)
    }
}
