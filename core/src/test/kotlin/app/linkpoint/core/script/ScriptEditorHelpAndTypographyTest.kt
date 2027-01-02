package app.linkpoint.core.script

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ScriptLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ScriptEditorHelpAndTypographyTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun identifierAtCursor_extractsLslSymbolAtStartMiddleAndEnd() {
        val source = "default {\n    state_entry() {\n        llSay(0, \"hello\");\n    }\n}"
        val idx = source.indexOf("llSay")
        assertEquals("llSay", ScriptAssistantEngine.identifierAtCursor(source, idx, ScriptLanguage.LSL))
        assertEquals("llSay", ScriptAssistantEngine.identifierAtCursor(source, idx + 2, ScriptLanguage.LSL))
        assertEquals("llSay", ScriptAssistantEngine.identifierAtCursor(source, idx + 5, ScriptLanguage.LSL))
    }

    @Test
    fun identifierAtCursor_extractsSluaDotQualifiedSymbol() {
        val source = "LLEvents.on(\"touch_start\", function()\n    ll.Say(0, \"hi\")\nend)"
        val llSayIdx = source.indexOf("ll.Say")
        assertEquals("ll.Say", ScriptAssistantEngine.identifierAtCursor(source, llSayIdx, ScriptLanguage.SLUA))
        assertEquals("ll.Say", ScriptAssistantEngine.identifierAtCursor(source, llSayIdx + 3, ScriptLanguage.SLUA))
        assertEquals("ll.Say", ScriptAssistantEngine.identifierAtCursor(source, llSayIdx + 6, ScriptLanguage.SLUA))

        val evIdx = source.indexOf("LLEvents.on")
        assertEquals("LLEvents.on", ScriptAssistantEngine.identifierAtCursor(source, evIdx + 10, ScriptLanguage.SLUA))
    }

    @Test
    fun identifierAtCursor_returnsNullInStringsCommentsAndNonIdentifiers() {
        val source = "// llSay comment\nstring msg = \"llSay\";\n    12345  "
        assertNull(ScriptAssistantEngine.identifierAtCursor(source, source.indexOf("llSay") + 2, ScriptLanguage.LSL))
        assertNull(ScriptAssistantEngine.identifierAtCursor(source, source.indexOf("\"llSay\"") + 3, ScriptLanguage.LSL))
        assertNull(ScriptAssistantEngine.identifierAtCursor(source, source.indexOf("12345") + 2, ScriptLanguage.LSL))
        assertNull(ScriptAssistantEngine.identifierAtCursor(source, source.length, ScriptLanguage.LSL))
        assertNull(ScriptAssistantEngine.identifierAtCursor("", 0, ScriptLanguage.LSL))
    }

    @Test
    fun keywordHelpUrl_buildsValidatedWikiUrlAndFallsBackForUnsafeInputs() {
        assertEquals("https://wiki.secondlife.com/wiki/llSay", ScriptWikiHelpLinks.keywordHelpUrl("llSay"))
        assertEquals("https://wiki.secondlife.com/wiki/ll.Say", ScriptWikiHelpLinks.keywordHelpUrl("ll.Say"))
        assertEquals(ScriptWikiHelpLinks.LSL_PORTAL_URL, ScriptWikiHelpLinks.keywordHelpUrl(null))
        assertEquals(ScriptWikiHelpLinks.LSL_PORTAL_URL, ScriptWikiHelpLinks.keywordHelpUrl("   "))
        assertEquals(ScriptWikiHelpLinks.LSL_PORTAL_URL, ScriptWikiHelpLinks.keywordHelpUrl("../Special:Search"))
        assertEquals(ScriptWikiHelpLinks.LSL_PORTAL_URL, ScriptWikiHelpLinks.keywordHelpUrl("llSay?action=edit"))
        assertEquals(ScriptWikiHelpLinks.LSL_PORTAL_URL, ScriptWikiHelpLinks.keywordHelpUrl("javascript:alert(1)"))
        assertEquals(ScriptWikiHelpLinks.LSL_PORTAL_URL, ScriptWikiHelpLinks.keywordHelpUrl("llSay#frag"))
        assertEquals(ScriptWikiHelpLinks.LSL_PORTAL_URL, ScriptWikiHelpLinks.keywordHelpUrl("two words"))
    }

    @Test
    fun validateWikiUrl_allowsOnlyStrictHttpsSecondLifeWikiUrls() {
        assertEquals(
            ScriptWikiHelpLinks.LSL_PORTAL_URL,
            ScriptWikiHelpLinks.validateWikiUrl(ScriptWikiHelpLinks.LSL_PORTAL_URL),
        )
        assertEquals(
            ScriptWikiHelpLinks.SCRIPT_LIBRARY_URL,
            ScriptWikiHelpLinks.validateWikiUrl(ScriptWikiHelpLinks.SCRIPT_LIBRARY_URL),
        )
        assertNull(ScriptWikiHelpLinks.validateWikiUrl("http://wiki.secondlife.com/wiki/llSay"))
        assertNull(ScriptWikiHelpLinks.validateWikiUrl("https://evil.example/wiki/llSay"))
        assertNull(ScriptWikiHelpLinks.validateWikiUrl("https://user@wiki.secondlife.com/wiki/llSay"))
        assertNull(ScriptWikiHelpLinks.validateWikiUrl("https://wiki.secondlife.com:8443/wiki/llSay"))
        assertNull(ScriptWikiHelpLinks.validateWikiUrl("https://wiki.secondlife.com/wiki/"))
        assertNull(ScriptWikiHelpLinks.validateWikiUrl("https://wiki.secondlife.com/wiki/../index.php"))
        assertNull(ScriptWikiHelpLinks.validateWikiUrl("https://wiki.secondlife.com/wiki/llSay foo"))
    }

    @Test
    fun typographyScaling_clampsAndScalesProportionally() {
        assertEquals(10, ScriptEditorTypography.clampFontSizeSp(4))
        assertEquals(10, ScriptEditorTypography.clampFontSizeSp(10))
        assertEquals(16, ScriptEditorTypography.clampFontSizeSp(16))
        assertEquals(24, ScriptEditorTypography.clampFontSizeSp(24))
        assertEquals(24, ScriptEditorTypography.clampFontSizeSp(48))

        assertEquals(16, ScriptEditorTypography.lineHeightSpFor(12))
        assertEquals(44, ScriptEditorTypography.lineNumberGutterWidthDp(12))
        assertTrue(ScriptEditorTypography.lineHeightSpFor(18) > ScriptEditorTypography.lineHeightSpFor(12))
        assertTrue(ScriptEditorTypography.lineNumberGutterWidthDp(18) > ScriptEditorTypography.lineNumberGutterWidthDp(12))
        assertTrue(ScriptEditorTypography.lineNumberGutterWidthDp(24) > ScriptEditorTypography.lineNumberGutterWidthDp(18))
    }
}
