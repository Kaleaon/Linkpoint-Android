package app.linkpoint.viewer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.lsl.LslPreprocessorConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PrefsLslPreprocessorTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun saveAndLoadLslPreprocessorConfig_persistsAllFieldsAndSanitizesBlankUri() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = Prefs(context)
        prefs.saveLslPreprocessorConfig(LslPreprocessorConfig())

        val defaults = prefs.loadLslPreprocessorConfig()
        assertFalse(defaults.enabled)
        assertFalse(defaults.optimizerEnabled)
        assertFalse(defaults.switchStatementEnabled)
        assertFalse(defaults.lazyListsEnabled)
        assertNull(defaults.localIncludeFolderUri)

        val updated = LslPreprocessorConfig(
            enabled = true,
            optimizerEnabled = true,
            switchStatementEnabled = true,
            lazyListsEnabled = true,
            localIncludeFolderUri = "content://com.android.externalstorage.documents/tree/primary%3ALSL",
        )
        prefs.saveLslPreprocessorConfig(updated)

        val reloaded = prefs.loadLslPreprocessorConfig()
        assertEquals(updated, reloaded)

        // Blank folder URI is sanitized to null.
        prefs.saveLslPreprocessorConfig(updated.copy(localIncludeFolderUri = "   "))
        assertNull(prefs.loadLslPreprocessorConfig().localIncludeFolderUri)
    }

    @Test
    fun prefsKeyRegistry_containsAllLslPreprocessorKeys() {
        val registered = PrefsKeyRegistry.EXACT_KEYS.map { it.key }.toSet()
        assertTrue(Prefs.KEY_LSL_PREPROCESSOR_ENABLED in registered)
        assertTrue(Prefs.KEY_LSL_PREPROC_OPTIMIZER in registered)
        assertTrue(Prefs.KEY_LSL_PREPROC_SWITCH in registered)
        assertTrue(Prefs.KEY_LSL_PREPROC_LAZY_LISTS in registered)
        assertTrue(Prefs.KEY_LSL_PREPROC_LOCAL_INCLUDE_URI in registered)
        assertTrue(Prefs.KEY_SCRIPT_EDITOR_FONT_SIZE_SP in registered)
    }

    @Test
    fun saveAndLoadScriptEditorFontSizeSp_defaultsClampsAndPersists() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = Prefs(context)
        assertEquals(12, prefs.loadScriptEditorFontSizeSp())

        prefs.saveScriptEditorFontSizeSp(18)
        assertEquals(18, prefs.loadScriptEditorFontSizeSp())

        prefs.saveScriptEditorFontSizeSp(4)
        assertEquals(10, prefs.loadScriptEditorFontSizeSp())

        prefs.saveScriptEditorFontSizeSp(42)
        assertEquals(24, prefs.loadScriptEditorFontSizeSp())
    }
}
