package app.linkpoint.viewer.ui.components

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.UntypedSelectedThemedChipScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Fast JVM static CI guardrail verifying that production UI sources do not introduce new
 * `ThemedChip(selected = ...)` calls omitting an explicit `role` parameter.
 *
 * Single-select pickers should use `ThemedRadioChipGroup` / `ThemedRadioChipStrip` /
 * `ThemedRadioChipRow` / `ThemedRadioChipLazyRow` + `RadioChip`, independent toggles should use
 * `ThemedToggleChip`, and stateless actions should use `ThemedActionChip`.
 */
class UntypedSelectedThemedChipGuardrailTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `untyped selected ThemedChip calls require explicit role or frozen allowlist`() {
        val uiSources = UntypedSelectedThemedChipScanner.loadUiSources()

        val violations = UntypedSelectedThemedChipScanner.findUnapprovedFiles(uiSources)
        assertTrue(
            "Unapproved ThemedChip(selected = ...) calls omitting an explicit role found " +
                "(use ThemedRadioChipGroup/Strip/Row/LazyRow, ThemedToggleChip, or pass " +
                "role = Role.RadioButton/Role.Checkbox): $violations",
            violations.isEmpty(),
        )

        val staleEntries = UntypedSelectedThemedChipScanner.findStaleAllowlistEntries(uiSources)
        assertTrue(
            "Stale UNTYPED_SELECTED_THEMED_CHIP_ALLOWLIST entries no longer trigger the scanner " +
                "(remove them): $staleEntries",
            staleEntries.isEmpty(),
        )
    }

    @Test
    fun `untyped selected ThemedChip scanner flags missing role and detects stale allowlist entries`() {
        val fixtureSources = mapOf(
            "components/ThemedRadioAndToggleChipPrimitives.kt" to "ThemedChip(selected = true, onClick = {}, label = {})",
            "LegacyAllowedSheet.kt" to "ThemedChip(selected = true, onClick = {}, label = {})",
            "NewUntypedPickerSheet.kt" to "ThemedChip(selected = true, onClick = {}, label = { Text(\"Option\") })",
            "ExplicitRadioRoleSheet.kt" to "ThemedChip(selected = true, role = Role.RadioButton, onClick = {}, label = { Text(\"Option\") })",
            "StatelessActionSheet.kt" to "ThemedChip(selected = null, onClick = {}, label = { Text(\"Run\") })",
            "MigratedRadioGroupSheet.kt" to "ThemedRadioChipGroup { RadioChip(selected = true, onClick = {}, label = { Text(\"One\") }) }",
            "MigratedToggleSheet.kt" to "ThemedToggleChip(checked = true, onClick = {}, label = { Text(\"Flag\") })",
            "CommentOnlyUntypedChipSheet.kt" to "/* ThemedChip(selected = true, onClick = {}, label = {}) */ Row {}",
        )
        val violations = UntypedSelectedThemedChipScanner.findUnapprovedFiles(
            uiSources = fixtureSources,
            allowlist = setOf("LegacyAllowedSheet.kt"),
        )
        assertEquals(
            listOf("NewUntypedPickerSheet.kt"),
            violations,
        )
        val staleEntries = UntypedSelectedThemedChipScanner.findStaleAllowlistEntries(
            uiSources = fixtureSources,
            allowlist = setOf("LegacyAllowedSheet.kt", "MigratedRadioGroupSheet.kt", "DeletedPickerSheet.kt"),
        )
        assertEquals(
            listOf("DeletedPickerSheet.kt", "MigratedRadioGroupSheet.kt"),
            staleEntries,
        )
    }
}
