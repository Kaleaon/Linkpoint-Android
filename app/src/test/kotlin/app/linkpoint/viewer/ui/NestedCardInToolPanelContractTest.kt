package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Static source contract guardrail ensuring the six audited Settings, Offline Grid, and
 * Parcel Admin panels never nest `ThemedCard` directly inside `ThemedToolPanel`, and that
 * `VoiceShortcutsSettingsSection` does not duplicate its panel title inside the panel body.
 */
class NestedCardInToolPanelContractTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val auditedPanelFiles = listOf(
        "app/linkpoint/viewer/ui/VoiceShortcutsSettingsSection.kt",
        "app/linkpoint/viewer/ui/SettingsScreenPanels.kt",
        "app/linkpoint/viewer/ui/BackupRestoreResetSection.kt",
        "app/linkpoint/viewer/ui/ChatTranslationSettingsSection.kt",
        "app/linkpoint/viewer/ui/ParcelAdminScreen.kt",
        "app/linkpoint/viewer/ui/OfflineGridScreen.kt",
    )

    @Test
    fun auditedPanelsDoNotNestThemedCardInsideThemedToolPanel() {
        val violations = mutableListOf<String>()
        for (relativePath in auditedPanelFiles) {
            val source = KotlinPackageSourceLookup.readAppSource(relativePath)
            val hits = findNestedThemedCardsInToolPanels(source)
            for (lineNumber in hits) {
                violations += "$relativePath:$lineNumber nests ThemedCard inside ThemedToolPanel"
            }
        }
        assertTrue(
            "Found nested ThemedCard inside ThemedToolPanel:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun voiceShortcutsPanelDoesNotRepeatPanelTitleInsideBody() {
        val source = KotlinPackageSourceLookup.readAppSource(
            "app/linkpoint/viewer/ui/VoiceShortcutsSettingsSection.kt",
        )
        val titleRefCount = Regex("""settings_voice_shortcuts_panel_title\b""")
            .findAll(source)
            .count()
        assertEquals(
            "VoiceShortcutsSettingsSection.kt must reference settings_voice_shortcuts_panel_title only once (in the ThemedToolPanel header)",
            1,
            titleRefCount,
        )
    }

    @Test
    fun backupAndParcelDraftBannersUseThemedInlineStatusBanner() {
        val backupSource = KotlinPackageSourceLookup.readAppSource(
            "app/linkpoint/viewer/ui/BackupRestoreResetSection.kt",
        )
        assertTrue(
            "BackupRestoreResetSection.kt must use ThemedInlineStatusBanner",
            backupSource.contains("ThemedInlineStatusBanner("),
        )
        assertTrue(
            "BackupRestoreResetSection.kt must preserve settings_backup_status_banner test tag",
            backupSource.contains("settings_backup_status_banner"),
        )

        val parcelSource = KotlinPackageSourceLookup.readAppSource(
            "app/linkpoint/viewer/ui/ParcelAdminScreen.kt",
        )
        assertTrue(
            "ParcelAdminScreen.kt must preserve parcel_draft_switch_banner test tag",
            parcelSource.contains("parcel_draft_switch_banner"),
        )
        assertTrue(
            "ParcelAdminScreen.kt must preserve parcel_draft_conflict_banner test tag",
            parcelSource.contains("parcel_draft_conflict_banner"),
        )
        assertFalse(
            "ParcelAdminScreen.kt must not use ThemedCard",
            parcelSource.contains("ThemedCard("),
        )
    }

    @Test
    fun scannerDetectsNestedThemedCardInsideThemedToolPanelAndIgnoresSiblings() {
        val violatingSource =
            """
            @Composable
            fun BadPanel() {
                ThemedToolPanel(title = "Outer") {
                    Column {
                        ThemedCard(modifier = Modifier.fillMaxWidth()) {
                            Text("Nested")
                        }
                    }
                }
            }
            """.trimIndent()
        val hits = findNestedThemedCardsInToolPanels(violatingSource)
        assertEquals("Expected nested ThemedCard on line 5 to be detected", listOf(5), hits)

        val cleanSource =
            """
            @Composable
            fun CleanPanel() {
                ThemedToolPanel(title = "Outer") {
                    // ThemedCard( inside a comment should be ignored
                    ThemedInlineStatusBanner(message = "ThemedCard( inside string")
                }
                ThemedCard(modifier = Modifier.fillMaxWidth()) {
                    Text("Sibling card outside ThemedToolPanel is allowed")
                }
            }
            """.trimIndent()
        assertTrue(
            "Expected clean source with comment, string, and sibling ThemedCard to pass",
            findNestedThemedCardsInToolPanels(cleanSource).isEmpty(),
        )
    }

    internal companion object {
        private val TOOL_PANEL_CALL = Regex("""\bThemedToolPanel\s*\(""")
        private val CARD_CALL = Regex("""\bThemedCard\s*\(""")

        /**
         * Returns 1-based line numbers of every `ThemedCard(` call occurring inside the trailing
         * content lambda of a `ThemedToolPanel(...) { ... }` block, ignoring comments and string
         * literals.
         */
        fun findNestedThemedCardsInToolPanels(source: String): List<Int> {
            val sanitized = stripCommentsAndStringsPreservingLines(source)
            val hits = mutableListOf<Int>()
            for (panelMatch in TOOL_PANEL_CALL.findAll(sanitized)) {
                val openParen = panelMatch.range.last
                val closeParen = findMatchingDelimiter(sanitized, openParen, '(', ')') ?: continue
                var cursor = closeParen + 1
                while (cursor < sanitized.length && sanitized[cursor].isWhitespace()) {
                    cursor++
                }
                if (cursor >= sanitized.length || sanitized[cursor] != '{') continue
                val closeBrace = findMatchingDelimiter(sanitized, cursor, '{', '}') ?: continue
                val body = sanitized.substring(cursor + 1, closeBrace)
                for (cardMatch in CARD_CALL.findAll(body)) {
                    val absoluteIndex = cursor + 1 + cardMatch.range.first
                    val lineNumber = sanitized.substring(0, absoluteIndex).count { it == '\n' } + 1
                    hits += lineNumber
                }
            }
            return hits
        }

        private fun findMatchingDelimiter(
            text: String,
            openIndex: Int,
            openChar: Char,
            closeChar: Char,
        ): Int? {
            var depth = 0
            for (i in openIndex until text.length) {
                when (text[i]) {
                    openChar -> depth++

                    closeChar -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
            }
            return null
        }

        private fun stripCommentsAndStringsPreservingLines(source: String): String {
            val out = StringBuilder(source.length)
            var i = 0
            while (i < source.length) {
                val c = source[i]
                val next = source.getOrNull(i + 1)
                when {
                    c == '/' && next == '/' -> {
                        while (i < source.length && source[i] != '\n') {
                            out.append(' ')
                            i++
                        }
                    }

                    c == '/' && next == '*' -> {
                        out.append("  ")
                        i += 2
                        while (i < source.length) {
                            if (source[i] == '*' && source.getOrNull(i + 1) == '/') {
                                out.append("  ")
                                i += 2
                                break
                            }
                            out.append(if (source[i] == '\n') '\n' else ' ')
                            i++
                        }
                    }

                    c == '"' && source.getOrNull(i + 1) == '"' && source.getOrNull(i + 2) == '"' -> {
                        out.append("   ")
                        i += 3
                        while (i < source.length) {
                            if (source[i] == '"' && source.getOrNull(i + 1) == '"' && source.getOrNull(i + 2) == '"') {
                                out.append("   ")
                                i += 3
                                break
                            }
                            out.append(if (source[i] == '\n') '\n' else ' ')
                            i++
                        }
                    }

                    c == '"' -> {
                        out.append(' ')
                        i++
                        while (i < source.length) {
                            val ch = source[i]
                            if (ch == '\\' && i + 1 < source.length) {
                                out.append("  ")
                                i += 2
                                continue
                            }
                            out.append(if (ch == '\n') '\n' else ' ')
                            i++
                            if (ch == '"') break
                        }
                    }

                    else -> {
                        out.append(c)
                        i++
                    }
                }
            }
            return out.toString()
        }
    }
}
