package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.CustomThemeCodec
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.Locale
import app.linkpoint.feature.settings.R as FeatureSettingsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class AppearanceStudioLocalizationComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var previousLocale: Locale

    @Before
    fun setUp() {
        previousLocale = Locale.getDefault()
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.install(
            stringProvider = { key ->
                val id = app.resources.getIdentifier(key.name.lowercase(Locale.ROOT), "string", app.packageName)
                if (id != 0) id else FeatureSettingsR.string.theme_studio_sheet_title
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureSettingsR.string.theme_studio_sheet_title
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @After
    fun tearDown() {
        Locale.setDefault(previousLocale)
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { 0 },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Test
    fun spanishLocaleLocalizesLauncherCardAndCollapsedPresetGroupHeader() {
        applyLocale("es-w411dp-h891dp", Locale.forLanguageTag("es"))
        val app = ApplicationProvider.getApplicationContext<Application>()
        val expectedLayout = app.getString(UiComponentsR.string.settings_theme_pack_swiss_name)
        val expectedPalette = app.getString(UiComponentsR.string.settings_theme_palette_pipboy_amber_name)
        val palette = Palettes.byKey("pipboy_amber")

        assertTrue(expectedLayout != LayoutPacks.SWISS.name)
        assertTrue(expectedPalette != palette.name)

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.SWISS,
            ) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    AppearanceStudioLauncherCard(
                        currentPaletteKey = palette.key,
                        crtEffectsEnabled = false,
                        onOpenStudio = {},
                    )
                    AppearanceColourPackSection(
                        currentPaletteKey = palette.key,
                        selectedFamily = PaletteFamily.ALL,
                        onSelectFamily = {},
                        onSelectPalette = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Launcher card renders both subtitle and card title with localized layout and palette names.
        val launcherMatches = composeRule.onAllNodesWithText(
            "$expectedLayout · $expectedPalette",
            substring = true,
        ).fetchSemanticsNodes()
        assertTrue("Expected localized launcher subtitle and title", launcherMatches.size >= 2)
        assertTrue(
            composeRule.onAllNodesWithText(palette.name, substring = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
        assertTrue(
            composeRule.onAllNodesWithText(LayoutPacks.SWISS.name, substring = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )

        val _ = composeRule.onNodeWithTag("preset_group_header_terminal_neon")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains(expectedPalette, substring = true)

        val serialized = CustomThemeCodec.themeFromPalette(palette, name = palette.name)
        assertEquals(palette.name, serialized.name)
        assertFalse(isCustomThemeDraftDirty(serialized, persistedTheme = null, activePalette = palette))
    }

    @Test
    fun spanishLocaleLocalizesBottomSheetHeaderAndResetPromptsWhilePreservingSavedCustomThemeName() {
        applyLocale("es-w411dp-h891dp", Locale.forLanguageTag("es"))
        val app = ApplicationProvider.getApplicationContext<Application>()
        val expectedLayout = app.getString(UiComponentsR.string.settings_theme_pack_stargate_name)
        val expectedPalette = app.getString(UiComponentsR.string.settings_theme_palette_pipboy_blue_name)
        val palette = Palettes.byKey("pipboy_blue")
        val host = createHost(app, "appearance_studio_es_sheet_test")
        host.setLayout(LayoutPacks.STARGATE.key)
        host.setPalette(palette.key)

        val savedCustomName = "Mi Tema Personalizado"
        val customTheme = CustomThemeCodec.themeFromPalette(palette, name = savedCustomName).copy(active = true)
        host.saveCustomTheme(customTheme)

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.STARGATE,
            ) {
                AppearanceBottomSheet(
                    host = host,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Saved custom theme title stays intact while the layout pack name is localized.
        val _ = composeRule.onNodeWithText(
            "$expectedLayout · $savedCustomName",
            substring = true,
            ignoreCase = true,
        ).assertExists()

        // Reset confirmation dialog displays the localized built-in palette name.
        clickThemeStudioReset()
        val _ = composeRule.onNodeWithText(expectedPalette, substring = true)
            .assertExists()

        // Confirming reset switches sheet subtitle and status banner to the localized palette name.
        val _ = composeRule.onNodeWithTag("theme_studio_reset_confirm").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText(
            "$expectedLayout · $expectedPalette",
            substring = true,
            ignoreCase = true,
        ).assertExists()
        val _ = composeRule.onNodeWithTag("theme_studio_status_banner")
            .assertExists()
            .assertTextContains(expectedPalette, substring = true)

        // Canonical English palette name remains unchanged for serialization.
        val canonicalDraft = CustomThemeCodec.themeFromPalette(palette, name = palette.name)
        assertEquals("Pip-Boy Vault Blue", canonicalDraft.name)
    }

    @Test
    fun arabicRtlLocaleLocalizesLauncherCardAndCollapsedPresetGroupHeader() {
        applyLocale("ar-ldrtl-w411dp-h891dp", Locale.forLanguageTag("ar"))
        val app = ApplicationProvider.getApplicationContext<Application>()
        val expectedLayout = app.getString(UiComponentsR.string.settings_theme_pack_swiss_name)
        val expectedPalette = app.getString(UiComponentsR.string.settings_theme_palette_pipboy_amber_name)
        val palette = Palettes.byKey("pipboy_amber")

        assertTrue(expectedLayout != LayoutPacks.SWISS.name)
        assertTrue(expectedPalette != palette.name)

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.SWISS,
            ) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    AppearanceStudioLauncherCard(
                        currentPaletteKey = palette.key,
                        crtEffectsEnabled = false,
                        onOpenStudio = {},
                    )
                    AppearanceColourPackSection(
                        currentPaletteKey = palette.key,
                        selectedFamily = PaletteFamily.ALL,
                        onSelectFamily = {},
                        onSelectPalette = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val launcherMatches = composeRule.onAllNodesWithText(
            "$expectedLayout · $expectedPalette",
            substring = true,
        ).fetchSemanticsNodes()
        assertTrue("Expected localized Arabic launcher subtitle and title", launcherMatches.size >= 2)
        assertTrue(
            composeRule.onAllNodesWithText(palette.name, substring = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
        val _ = composeRule.onNodeWithTag("preset_group_header_terminal_neon")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains(expectedPalette, substring = true)

        val serialized = CustomThemeCodec.themeFromPalette(palette, name = palette.name)
        assertEquals(palette.name, serialized.name)
        assertFalse(isCustomThemeDraftDirty(serialized, persistedTheme = null, activePalette = palette))
    }

    @Test
    fun arabicRtlLocaleLocalizesBottomSheetHeaderAndImmediateResetStatus() {
        applyLocale("ar-ldrtl-w411dp-h891dp", Locale.forLanguageTag("ar"))
        val app = ApplicationProvider.getApplicationContext<Application>()
        val expectedLayout = app.getString(UiComponentsR.string.settings_theme_pack_swiss_name)
        val expectedPalette = app.getString(UiComponentsR.string.settings_theme_palette_pipboy_amber_name)
        val palette = Palettes.byKey("pipboy_amber")
        val host = createHost(app, "appearance_studio_ar_sheet_test")
        host.setLayout(LayoutPacks.SWISS.key)
        host.setPalette(palette.key)

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.SWISS,
            ) {
                AppearanceBottomSheet(
                    host = host,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("$expectedLayout · $expectedPalette", substring = true)
            .assertExists()

        // Trigger immediate reset (no custom theme saved) and verify localized status message.
        clickThemeStudioReset()
        val _ = composeRule.onNodeWithTag("theme_studio_status_banner")
            .assertExists()
            .assertTextContains(expectedPalette, substring = true)

        val serialized = CustomThemeCodec.themeFromPalette(palette, name = palette.name)
        assertEquals(palette.name, serialized.name)
    }

    private fun clickThemeStudioReset() {
        if (composeRule.onAllNodesWithTag("theme_studio_more_actions").fetchSemanticsNodes().isNotEmpty()) {
            val _ = composeRule.onNodeWithTag("theme_studio_more_actions").performClick()
            composeRule.waitForIdle()
        }
        val _ = composeRule.onNodeWithTag("theme_studio_reset").performClick()
        composeRule.waitForIdle()
    }

    private fun applyLocale(qualifiers: String, locale: Locale) {
        Locale.setDefault(locale)
        RuntimeEnvironment.setQualifiers(qualifiers)
    }

    private fun createHost(app: Application, prefsName: String): ViewerHost {
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD))
    }
}
