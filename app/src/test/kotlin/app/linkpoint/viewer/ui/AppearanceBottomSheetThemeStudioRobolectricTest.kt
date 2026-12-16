package app.linkpoint.viewer.ui

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.SettingsBackupCodec
import app.linkpoint.viewer.data.SettingsBackupParseResult
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.theme.CustomThemeCodec
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ThemeValidationError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class AppearanceBottomSheetThemeStudioRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun threeTabsRenderWith48dpTouchTargetsAndSwitchBetweenCustomizePalettesAndLayouts() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.resetCustomTheme()

        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsState()
            LinkpointTheme(palette = Palettes.byKey(paletteKey), layout = LayoutPacks.DEFAULT) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        // Tabs meet 48dp minimum height
        val _ = composeRule.onNodeWithTag("appearance_tab_customize").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("appearance_tab_palettes").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("appearance_tab_layouts").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        // Footer actions meet 48dp minimum height
        val _ = composeRule.onNodeWithTag("theme_studio_save").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("theme_studio_share").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("theme_studio_export").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("theme_studio_import").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("theme_studio_reset").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        // All 15 tokens exist and meet 48dp touch height
        for (token in CustomThemeCodec.EDITABLE_THEME_TOKENS) {
            val _ = composeRule.onNodeWithTag("theme_token_${token.key}")
                .performScrollTo()
                .assertHeightIsAtLeast(48.dp)
        }

        // Switch to Palettes tab
        val _ = composeRule.onNodeWithTag("appearance_tab_palettes")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_tab_palettes").assertIsSelected()
        val _ = composeRule.onNodeWithTag("appearance_featured_combos").assertExists()

        // Switch to Layouts tab
        val _ = composeRule.onNodeWithTag("appearance_tab_layouts")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_tab_layouts").assertIsSelected()
        val _ = composeRule.onNodeWithTag("appearance_large_type_switch").assertExists()
    }

    @Test
    fun editingTokenTriggersLivePreviewContrastWarningSaveAndReset() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setPalette("ink")
        app.host.resetCustomTheme()

        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsState()
            val customTheme by app.host.customTheme.collectAsState()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.DEFAULT,
                customTheme = customTheme,
            ) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        // Rename theme (and verify 48-char cap)
        composeRule.onNodeWithTag("theme_studio_name_input").performTextClearance()
        composeRule.onNodeWithTag("theme_studio_name_input").performTextInput("Midnight Phosphor")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("theme_studio_name_counter").assertTextContains("17/48")

        // Open Muted text (ink2) color picker and set it to match surf (#101A1C) -> 1.0:1 low contrast
        val _ = composeRule.onNodeWithTag("theme_token_ink2")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("color_picker_hex_input").performTextClearance()
        composeRule.onNodeWithTag("color_picker_hex_input").performTextInput("#101A1C")
        val _ = composeRule.onNodeWithTag("color_picker_done")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // Live preview updated immediately and Low contrast banner lists failing pair
        assertEquals("#101A1C", app.host.customTheme.value?.colors?.get("ink2"))
        val _ = composeRule.onNodeWithTag("theme_studio_contrast_warning")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Muted text on surface: 1.0:1", substring = true)

        // Save to device persists to Prefs
        val _ = composeRule.onNodeWithTag("theme_studio_save")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertTrue(app.host.prefs.customThemeJson.contains("Midnight Phosphor"))
        assertTrue(app.host.prefs.customThemeJson.contains("#101A1C"))

        // Malformed import fails closed and leaves active saved theme intact
        val badImport = app.host.importCustomThemeJson("""{"version":99,"colors":{}}""")
        assertFalse(badImport.valid)
        assertEquals("Midnight Phosphor", app.host.customTheme.value?.name)

        // Settings backup and reset include custom_theme_v1
        val backupJson = app.host.exportSettingsBackupJson(setOf(SettingsCategory.APPEARANCE_UI))
        assertTrue(backupJson.contains("custom_theme_v1"))
        val parsedBackup = SettingsBackupCodec.decode(backupJson)
        assertTrue(parsedBackup is SettingsBackupParseResult.Success)

        val _ = app.host.resetSettingsCategories(setOf(SettingsCategory.APPEARANCE_UI))
        assertNull(app.host.customTheme.value)
        assertEquals("", app.host.prefs.customThemeJson)

        val doc = (parsedBackup as SettingsBackupParseResult.Success).document
        val _ = app.host.importSettingsBackup(doc, setOf(SettingsCategory.APPEARANCE_UI))
        assertNotNull(app.host.customTheme.value)
        assertEquals("Midnight Phosphor", app.host.customTheme.value?.name)

        // Reset button clears custom theme
        val _ = composeRule.onNodeWithTag("theme_studio_reset")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertNull(app.host.customTheme.value)
        assertEquals("", app.host.prefs.customThemeJson)
    }

    @Test
    @Config(sdk = [35], qualifiers = "es", application = TestLinkpointApp::class)
    fun themeStudioRendersLocalizedChromeTokensContrastAndValidationErrorsInSpanish() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setPalette("ink")
        app.host.resetCustomTheme()

        var formattedVersionError = ""
        var formattedMissingTokenError = ""

        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsState()
            val customTheme by app.host.customTheme.collectAsState()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.DEFAULT,
                customTheme = customTheme,
            ) {
                formattedVersionError = ThemeValidationError.UnsupportedVersion("2").formatLocalized()
                formattedMissingTokenError = ThemeValidationError.MissingRequiredToken(
                    tokenKey = "pri",
                    labelRes = R.string.theme_studio_token_pri,
                ).formatLocalized()
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        // Tabs and footer render in Spanish
        val _ = composeRule.onNodeWithTag("appearance_tab_customize").assertTextContains("Personalizar")
        val _ = composeRule.onNodeWithTag("appearance_tab_palettes").assertTextContains("Paletas")
        val _ = composeRule.onNodeWithTag("appearance_tab_layouts").assertTextContains("Diseños")
        val _ = composeRule.onNodeWithTag("theme_studio_save").assertTextContains("Guardar en el dispositivo")
        val _ = composeRule.onNodeWithTag("theme_studio_share").assertTextContains("Compartir enlace")
        val _ = composeRule.onNodeWithTag("theme_studio_export").assertTextContains("Exportar JSON")
        val _ = composeRule.onNodeWithTag("theme_studio_import").assertTextContains("Importar")
        val _ = composeRule.onNodeWithTag("theme_studio_reset").assertTextContains("Restablecer")

        // Token tile label renders in Spanish
        val _ = composeRule.onNodeWithTag("theme_token_ink2")
            .performScrollTo()
            .assertTextContains("Texto atenuado", substring = true)

        // Trigger low contrast warning and verify Spanish title and contrast pair label
        val _ = composeRule.onNodeWithTag("theme_token_ink2")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("color_picker_hex_input").performTextClearance()
        composeRule.onNodeWithTag("color_picker_hex_input").performTextInput("#101A1C")
        val _ = composeRule.onNodeWithTag("color_picker_done")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("theme_studio_contrast_warning")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Bajo contraste", substring = true)
            .assertTextContains("Texto atenuado sobre superficie:", substring = true)

        // Save status banner renders in Spanish
        val _ = composeRule.onNodeWithTag("theme_studio_save")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("theme_studio_status_banner")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Guardado en el dispositivo").assertIsDisplayed()

        // Sheet title renders in Spanish
        val _ = composeRule.onNodeWithText("Estudio de temas").assertExists()

        // Typed validation errors format in Spanish
        assertTrue(formattedVersionError.contains("Versión de tema no compatible"))
        assertTrue(formattedMissingTokenError.contains("Falta el token de color obligatorio"))
        assertTrue(formattedMissingTokenError.contains("Primario"))
    }
}
