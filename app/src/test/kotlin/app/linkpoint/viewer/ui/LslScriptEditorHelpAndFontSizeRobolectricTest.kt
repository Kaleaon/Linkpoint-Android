package app.linkpoint.viewer.ui

import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.script.ScriptEditorTypography
import app.linkpoint.core.script.ScriptWikiHelpLinks
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.loadScriptEditorFontSizeSp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LslScriptEditorHelpAndFontSizeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleInventoryScript(
        id: String = "44444444-2222-4333-8444-555555555555",
        ownerMask: Long = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY,
    ): InventoryItem = InventoryItem(
        id = UUID.fromString(id),
        parentId = UUID.fromString("00000000-0000-4000-8000-000000000001"),
        name = "greeter_script.lsl",
        assetType = 10,
        invType = 10,
        description = "",
        assetId = null,
        ownerMask = ownerMask,
    )

    @Test
    fun helpMenuAndTextSizeButtonsHave48dpTargetsAndLaunchWikiUrls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setScriptEditorFontSizeSp(ScriptEditorTypography.DEFAULT_FONT_SIZE_SP)
        val shadowApp = Shadows.shadowOf(app)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    inventoryItem = sampleInventoryScript(),
                    onDismiss = {},
                    readOnly = false,
                    isNewScript = true,
                )
            }
        }
        composeRule.waitForIdle()

        val textSizeBtn = composeRule.onNodeWithTag("lsl_text_size_toggle_button")
        val _ = textSizeBtn.assertIsDisplayed()
        val textSizeBounds = textSizeBtn.getUnclippedBoundsInRoot()
        assertTrue("Expected >= 48dp width, got ${textSizeBounds.width}", textSizeBounds.width >= 48.dp)
        assertTrue("Expected >= 48dp height, got ${textSizeBounds.height}", textSizeBounds.height >= 48.dp)

        val helpBtn = composeRule.onNodeWithTag("lsl_help_menu_button")
        val _ = helpBtn.assertIsDisplayed()
        val helpBounds = helpBtn.getUnclippedBoundsInRoot()
        assertTrue("Expected >= 48dp width, got ${helpBounds.width}", helpBounds.width >= 48.dp)
        assertTrue("Expected >= 48dp height, got ${helpBounds.height}", helpBounds.height >= 48.dp)

        // Replace source so cursor lands at end of `llSay`.
        composeRule.onNodeWithTag("lsl_source_input").performTextReplacement("llSay")
        composeRule.waitForIdle()

        val _ = helpBtn.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_help_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_help_keyword_item")
            .assertIsDisplayed()
            .assertTextContains("llSay", substring = true)
        val _ = composeRule.onNodeWithTag("lsl_help_portal_item").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_help_library_item").assertIsDisplayed()

        // Tap Keyword Help -> launches wiki page for llSay.
        val _ = composeRule.onNodeWithTag("lsl_help_keyword_item").performClick()
        composeRule.waitForIdle()

        val keywordIntent = shadowApp.nextStartedActivity
        assertNotNull("Expected ACTION_VIEW intent for Keyword Help", keywordIntent)
        assertEquals(Intent.ACTION_VIEW, keywordIntent.action)
        assertEquals("https://wiki.secondlife.com/wiki/llSay", keywordIntent.dataString)

        // Tap Script Library -> launches LSL_Library.
        val _ = helpBtn.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_help_library_item").performClick()
        composeRule.waitForIdle()

        val libraryIntent = shadowApp.nextStartedActivity
        assertNotNull("Expected ACTION_VIEW intent for Script Library", libraryIntent)
        assertEquals(Intent.ACTION_VIEW, libraryIntent.action)
        assertEquals(ScriptWikiHelpLinks.SCRIPT_LIBRARY_URL, libraryIntent.dataString)

        // Cursor on whitespace -> Keyword Help falls back to LSL_Portal.
        composeRule.onNodeWithTag("lsl_source_input").performTextReplacement("   ")
        composeRule.waitForIdle()
        val _ = helpBtn.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_help_keyword_item").performClick()
        composeRule.waitForIdle()

        val portalIntent = shadowApp.nextStartedActivity
        assertNotNull("Expected ACTION_VIEW fallback intent for LSL Portal", portalIntent)
        assertEquals(Intent.ACTION_VIEW, portalIntent.action)
        assertEquals(ScriptWikiHelpLinks.LSL_PORTAL_URL, portalIntent.dataString)
    }

    @Test
    fun readOnlyToolbarKeepsHelpMenuAndTextSizeControlsEnabled() {
        var fontSizeToggled = false
        var keywordHelpOpened = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScriptEditorToolbar(
                    activeLanguageLabel = "LSL · Mono",
                    canShowEditorTools = true,
                    readOnly = true,
                    canUndo = false,
                    canRedo = false,
                    availableSnippets = emptyList(),
                    showSearchToolbar = false,
                    lintErrorCount = 0,
                    lintWarningCount = 0,
                    lintBannerExpanded = false,
                    showDictateButton = false,
                    isDictating = false,
                    onToggleLintBanner = {},
                    onToggleDictation = {},
                    onUndo = {},
                    onRedo = {},
                    onInsertSnippet = {},
                    onToggleSearch = {},
                    showFontSizeStrip = false,
                    onToggleFontSizeStrip = { fontSizeToggled = true },
                    detectedHelpSymbol = "llSay",
                    onOpenKeywordHelp = { keywordHelpOpened = true },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_text_size_toggle_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        assertTrue("Expected Text Size toggle callback in read-only mode", fontSizeToggled)

        val _ = composeRule.onNodeWithTag("lsl_help_menu_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_help_keyword_item")
            .assertIsDisplayed()
            .assertTextContains("llSay", substring = true)
            .performClick()
        assertTrue("Expected Keyword Help callback in read-only mode", keywordHelpOpened)
    }

    @Test
    fun textSizeStripAdjustsPersistsRestoresOnReopenAndResets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setScriptEditorFontSizeSp(ScriptEditorTypography.DEFAULT_FONT_SIZE_SP)
        var showEditor by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showEditor) {
                    LslScriptEditorDialog(
                        host = app.host,
                        inventoryItem = sampleInventoryScript(id = "55555555-2222-4333-8444-555555555555"),
                        onDismiss = {},
                        readOnly = false,
                        isNewScript = true,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_text_size_toggle_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_font_size_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_font_size_readout").assertTextContains("12 sp")
        val _ = composeRule.onNodeWithTag("lsl_font_size_reset").assertIsNotEnabled()

        val incBtn = composeRule.onNodeWithTag("lsl_font_size_increase")
        val incBounds = incBtn.getUnclippedBoundsInRoot()
        assertTrue("Expected >= 48dp height, got ${incBounds.height}", incBounds.height >= 48.dp)

        // Increase twice: 12 -> 14 sp.
        val _ = incBtn.performClick()
        val _ = incBtn.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_font_size_readout").assertTextContains("14 sp")
        val _ = composeRule.onNodeWithTag("lsl_font_size_reset").assertIsEnabled()
        assertEquals(14, app.host.scriptEditorFontSizeSp.value)
        assertEquals(14, app.host.prefs.loadScriptEditorFontSizeSp())

        // Close and reopen editor -> persisted 14 sp is restored.
        showEditor = false
        composeRule.waitForIdle()
        showEditor = true
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_text_size_toggle_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_font_size_readout").assertTextContains("14 sp")

        // Decrease to 13 sp, then Reset back to 12 sp.
        val _ = composeRule.onNodeWithTag("lsl_font_size_decrease").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_font_size_readout").assertTextContains("13 sp")

        val _ = composeRule.onNodeWithTag("lsl_font_size_reset").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_font_size_readout").assertTextContains("12 sp")
        assertEquals(12, app.host.scriptEditorFontSizeSp.value)
        assertEquals(12, app.host.prefs.loadScriptEditorFontSizeSp())
    }
}
