package app.linkpoint.viewer.ui

import app.linkpoint.core.ClickableSemanticsScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Static accessibility guardrail verifying that every `Modifier.audioCombinedClickable` call
 * in `app/src/main/kotlin/app/linkpoint/viewer/ui/` explicitly supplies a non-null `role`,
 * a non-null `onClickLabel`, and a non-null `onLongClickLabel` whenever `onLongClick` is
 * non-null.
 */
class ClickableSemanticsAuditTest {

    @Test
    fun allAudioCombinedClickableCallsInUiScreensProvideRoleAndActionLabels() {
        val uiRoots = ClickableSemanticsScanner.resolveUiRoots()
        val violations = ClickableSemanticsScanner.scanDirectories(uiRoots)

        assertTrue(
            "audioCombinedClickable calls missing explicit role, onClickLabel, or onLongClickLabel:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerRejectsMissingRoleOrLabelsAndAcceptsCompliantCalls() {
        val sampleSource =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.ui.Modifier
            import androidx.compose.ui.semantics.Role
            fun SampleScreen(enableDrag: Boolean) {
                val missingAll = Modifier.audioCombinedClickable(
                    onClick = {},
                    onLongClick = {},
                )
                val missingLongLabel = Modifier.audioCombinedClickable(
                    role = Role.Button,
                    onClickLabel = "Open",
                    onClick = {},
                    onLongClick = {},
                )
                val nullRole = Modifier.audioCombinedClickable(
                    role = null,
                    onClickLabel = "Open",
                    onClick = {},
                )
                val compliantWithLongClick = Modifier.audioCombinedClickable(
                    role = Role.Button,
                    onClickLabel = "Open folder",
                    onLongClickLabel = "Select items",
                    onClick = {},
                    onLongClick = {},
                )
                val compliantWithoutLongClick = Modifier.audioCombinedClickable(
                    role = Role.Button,
                    onClickLabel = "Open item",
                    onClick = {},
                    onLongClick = null,
                )
                val compliantConditionalDrag = Modifier.audioCombinedClickable(
                    role = Role.Button,
                    onClickLabel = "Open item",
                    onLongClickLabel = if (enableDrag) null else "Select items",
                    onClick = {},
                    onLongClick = if (enableDrag) null else { },
                )
                val themedMissingLongLabel = Modifier.themedAudioCombinedClickable(
                    role = Role.Button,
                    onClickLabel = "Open",
                    onClick = {},
                    onLongClick = {},
                )
                val themedCompliant = Modifier.themedAudioCombinedClickable(
                    role = Role.Button,
                    onClickLabel = "Open folder",
                    onLongClickLabel = "Select items",
                    onClick = {},
                    onLongClick = {},
                )
            }
            """.trimIndent()

        val violations = ClickableSemanticsScanner.scanSource("SampleScreen.kt", sampleSource)
        assertEquals(
            "Expected 6 violations (3 on missingAll, 1 on missingLongLabel, 1 on nullRole, 1 on themedMissingLongLabel), got:\n" +
                violations.joinToString("\n"),
            6,
            violations.size,
        )
        assertTrue(
            "Exempt primitive file must pass without violations",
            ClickableSemanticsScanner.scanSource("components/LinkpointUiAudio.kt", sampleSource).isEmpty(),
        )
    }

    @Test
    fun scannerMasksDoubleQuoteCharLiteralsWithoutHidingSubsequentCalls() {
        val sourceWithCharLiterals =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.ui.Modifier
            fun LexerSample(ch: Char) {
                val quote = ch == '"' || ch == '\"' || ch == '\'' || ch == '\\'
                val missingSemantics = Modifier.audioCombinedClickable(
                    onClick = {},
                )
            }
            """.trimIndent()

        val violations = ClickableSemanticsScanner.scanSource("LexerSample.kt", sourceWithCharLiterals)
        assertEquals(
            "Expected 2 violations (missing role and onClickLabel) after char literals, got:\n" +
                violations.joinToString("\n"),
            2,
            violations.size,
        )
    }

    @Test
    fun scannerRejectsOptOutWithoutCompanionControlAndAcceptsDeclaredOrEnabledCalls() {
        val sampleSource =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.ui.Modifier
            import androidx.compose.ui.semantics.Role
            fun KeypadSample(allowShortcut: Boolean) {
                val optedOutWithoutCompanion = Modifier.audioCombinedClickable(
                    role = Role.Button,
                    onClickLabel = "Open",
                    onLongClickLabel = "Manage",
                    enableLongClickKeypadShortcut = false,
                    onClick = {},
                    onLongClick = {},
                )
                val conditionalOptOutWithoutCompanion = Modifier.audioCombinedClickable(
                    role = Role.Button,
                    onClickLabel = "Open",
                    onLongClickLabel = "Manage",
                    enableLongClickKeypadShortcut = allowShortcut,
                    onClick = {},
                    onLongClick = {},
                )
                // focusable-companion-control: Trailing manage ThemedIconButton
                val optedOutWithCompanion = Modifier.audioCombinedClickable(
                    role = Role.Button,
                    onClickLabel = "Open",
                    onLongClickLabel = "Manage",
                    enableLongClickKeypadShortcut = false,
                    onClick = {},
                    onLongClick = {},
                )
                val explicitlyEnabled = Modifier.audioCombinedClickable(
                    role = Role.Button,
                    onClickLabel = "Open",
                    onLongClickLabel = "Manage",
                    enableLongClickKeypadShortcut = true,
                    onClick = {},
                    onLongClick = {},
                )
                val optedOutWithoutLongClick = Modifier.audioCombinedClickable(
                    role = Role.Button,
                    onClickLabel = "Open",
                    enableLongClickKeypadShortcut = false,
                    onClick = {},
                    onLongClick = null,
                )
            }
            """.trimIndent()

        val violations = ClickableSemanticsScanner.scanSource("KeypadSample.kt", sampleSource)
        assertEquals(
            "Expected 2 violations (optedOutWithoutCompanion and conditionalOptOutWithoutCompanion), got:\n" +
                violations.joinToString("\n"),
            2,
            violations.size,
        )
        assertTrue(
            "Violations should mention focusable companion control",
            violations.all { it.reason.contains("focusable companion control") },
        )
    }

    @Test
    fun scannerRequiresKeypadShortcutOrCompanionControlDeclarationWhenLongClickIsNonNull() {
        val sampleSource =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.ui.Modifier
            import androidx.compose.ui.semantics.Role
            fun KeypadAuditSample(reserveMenuKey: Boolean) {
                val optedOutWithoutCompanion = Modifier.audioCombinedClickable(
                    role = Role.Button,
                    onClickLabel = "Apply",
                    onLongClickLabel = "Manage",
                    keypadLongClickShortcutEnabled = false,
                    onClick = {},
                    onLongClick = {},
                )
                val conditionalOptOutWithoutCompanion = Modifier.audioCombinedClickable(
                    role = Role.Button,
                    onClickLabel = "Apply",
                    onLongClickLabel = "Manage",
                    keypadLongClickShortcutEnabled = !reserveMenuKey,
                    onClick = {},
                    onLongClick = {},
                )
                // keypad-companion-control: trailing focusable manage ThemedIconButton
                val optedOutWithCompanion = Modifier.audioCombinedClickable(
                    role = Role.Button,
                    onClickLabel = "Apply",
                    onLongClickLabel = "Manage",
                    keypadLongClickShortcutEnabled = false,
                    onClick = {},
                    onLongClick = {},
                )
                val explicitShortcutEnabled = Modifier.audioCombinedClickable(
                    role = Role.Button,
                    onClickLabel = "Apply",
                    onLongClickLabel = "Manage",
                    keypadLongClickShortcutEnabled = true,
                    onClick = {},
                    onLongClick = {},
                )
                val optedOutWithoutLongClick = Modifier.audioCombinedClickable(
                    role = Role.Button,
                    onClickLabel = "Apply",
                    keypadLongClickShortcutEnabled = false,
                    onClick = {},
                    onLongClick = null,
                )
            }
            """.trimIndent()

        val violations = ClickableSemanticsScanner.scanSource("KeypadAuditSample.kt", sampleSource)
        assertEquals(
            "Expected 2 violations (optedOutWithoutCompanion and conditionalOptOutWithoutCompanion), got:\n" +
                violations.joinToString("\n"),
            2,
            violations.size,
        )
        assertTrue(violations.all { it.reason.contains("keypad-companion-control") })
    }
}
