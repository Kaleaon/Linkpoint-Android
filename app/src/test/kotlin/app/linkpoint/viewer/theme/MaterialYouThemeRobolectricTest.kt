package app.linkpoint.viewer.theme

import android.app.UiModeManager
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import androidx.activity.ComponentActivity
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.BubbleChatActivity
import app.linkpoint.viewer.MainActivity
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ui.AppearanceBottomSheet
import app.linkpoint.viewer.ui.SettingsHeroBanner
import app.linkpoint.viewer.ui.rememberMaterialYouPreviewSwatches
import app.linkpoint.viewer.ui.settingsPanelSearchText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MaterialYouThemeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun materialYouFollowsOsLightModeAndAppliesLightSystemBars() {
        var observedScheme: ColorScheme? = null
        var observedExtra: LinkpointColors? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey(Palettes.MATERIAL_YOU_KEY),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                observedScheme = MaterialTheme.colorScheme
                observedExtra = LocalLinkpoint.current
                Text("Material You Light")
            }
        }
        composeRule.waitForIdle()

        assertNotNull(observedScheme)
        assertNotNull(observedExtra)
        assertTrue("Material You in OS light mode must resolve isLight == true", observedExtra!!.isLight)
        val insetsController = WindowCompat.getInsetsController(
            composeRule.activity.window,
            composeRule.activity.window.decorView,
        )
        assertTrue(
            "Material You in OS light mode must use dark status bar icons",
            insetsController.isAppearanceLightStatusBars,
        )
        assertTrue(
            "Material You in OS light mode must use dark navigation bar icons",
            insetsController.isAppearanceLightNavigationBars,
        )
    }

    @Test
    @Config(qualifiers = "+night")
    fun materialYouFollowsOsDarkModeAndAppliesDarkSystemBars() {
        var observedScheme: ColorScheme? = null
        var observedExtra: LinkpointColors? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey(Palettes.MATERIAL_YOU_KEY),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                observedScheme = MaterialTheme.colorScheme
                observedExtra = LocalLinkpoint.current
                Text("Material You Dark")
            }
        }
        composeRule.waitForIdle()

        assertNotNull(observedScheme)
        assertNotNull(observedExtra)
        assertFalse("Material You in OS dark mode must resolve isLight == false", observedExtra!!.isLight)
        val insetsController = WindowCompat.getInsetsController(
            composeRule.activity.window,
            composeRule.activity.window.decorView,
        )
        assertFalse(
            "Material You in OS dark mode must use light status bar icons",
            insetsController.isAppearanceLightStatusBars,
        )
        assertFalse(
            "Material You in OS dark mode must use light navigation bar icons",
            insetsController.isAppearanceLightNavigationBars,
        )
    }

    @Test
    fun mainActivityFlipsSystemBarsWithMaterialYouUiModeToggle() {
        verifyActivityFlipsSystemBarsWithMaterialYouUiModeToggle(MainActivity::class.java)
    }

    @Test
    fun bubbleChatActivityFlipsSystemBarsWithMaterialYouUiModeToggle() {
        verifyActivityFlipsSystemBarsWithMaterialYouUiModeToggle(BubbleChatActivity::class.java)
    }

    private fun <T : ComponentActivity> verifyActivityFlipsSystemBarsWithMaterialYouUiModeToggle(
        activityClass: Class<T>,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setLayout(LayoutPacks.M3_EXPRESSIVE.key)
        app.host.setPalette(Palettes.MATERIAL_YOU_KEY)
        assertEquals(Palettes.MATERIAL_YOU_KEY, app.host.prefs.paletteKey)

        val controller = Robolectric.buildActivity(activityClass).setup()
        try {
            val activity = controller.get()
            Shadows.shadowOf(activity.mainLooper).idle()

            val insetsController = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            assertTrue(
                "${activityClass.simpleName} should start with light system bars under OS light mode",
                insetsController.isAppearanceLightStatusBars,
            )

            val nightConfig = Configuration(activity.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
            }
            val _ = controller.configurationChange(nightConfig)
            activity.window.decorView.dispatchConfigurationChanged(nightConfig)
            Shadows.shadowOf(activity.mainLooper).idleFor(Duration.ofMillis(100))
            composeRule.waitForIdle()

            assertFalse("${activityClass.simpleName} must not be destroyed on uiMode toggle", activity.isDestroyed)
            assertFalse(
                "${activityClass.simpleName} should switch to dark system bars when OS flips to night mode",
                insetsController.isAppearanceLightStatusBars,
            )
        } finally {
            val _ = controller.pause().stop().destroy()
        }
    }

    @Test
    fun appearanceBottomSheetSelectsMaterialYouPersistsKeyAndClearsCustomTheme() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setPalette("ink")
        app.host.saveCustomTheme(
            CustomThemeCodec.themeFromPalette(Palettes.byKey("ink"), name = "Before Material You", active = true),
        )
        assertNotNull(app.host.customTheme.value)

        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsStateWithLifecycle()
            val customTheme by app.host.customTheme.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.M3_EXPRESSIVE,
                customTheme = customTheme,
            ) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_tab_palettes")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("featured_combo_m3_material_you").assertExists()
        val _ = composeRule.onNodeWithTag("palette_material_you")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(Palettes.MATERIAL_YOU_KEY, app.host.palette.value)
        assertEquals(Palettes.MATERIAL_YOU_KEY, app.host.prefs.paletteKey)
        assertNull("Selecting Material You must clear active customTheme", app.host.customTheme.value)
        assertEquals("", app.host.prefs.customThemeJson)
        val _ = composeRule.onNodeWithTag("palette_material_you").assertIsSelected()
        composeRule.onNodeWithTag("palette_family_dynamic").assertDoesNotExist()
        val dynamicLabel = composeRule.activity.getString(R.string.enum_palette_family_dynamic)
        assertTrue(
            "Appearance Studio active theme badge must display Dynamic label when Material You is active",
            composeRule.onAllNodesWithText(dynamicLabel, substring = true).fetchSemanticsNodes().isNotEmpty(),
        )
    }

    @Test
    fun samePolarityWallpaperUpdateRefreshesDynamicThemeAndPreviewSwatchesWithoutRebuildingOnRotation() {
        val baseContext = composeRule.activity
        val initialPrimaryArgb = 0xFF1E4E8C.toInt()
        val colorOverrides = mutableMapOf(
            android.R.color.system_accent1_500 to 0xFF2B6CB0.toInt(),
            android.R.color.system_accent1_600 to initialPrimaryArgb,
            android.R.color.system_primary_light to initialPrimaryArgb,
            android.R.color.system_accent2_500 to 0xFF4A5568.toInt(),
            android.R.color.system_accent2_600 to 0xFF2D3748.toInt(),
            android.R.color.system_secondary_light to 0xFF2D3748.toInt(),
            android.R.color.system_neutral1_500 to 0xFF718096.toInt(),
        )
        val mutableResources = MutableSystemColorsResources(baseContext.resources, colorOverrides)
        val wrappedContext = object : ContextWrapper(baseContext) {
            override fun getResources(): Resources = mutableResources
        }

        var configState by mutableStateOf(Configuration(baseContext.resources.configuration))
        var observedRawDynamic: ColorScheme? = null
        var observedThemeScheme: ColorScheme? = null
        var observedSwatches: List<Color> = emptyList()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalContext provides wrappedContext,
                LocalConfiguration provides configState,
            ) {
                observedRawDynamic = rememberPlatformDynamicColorScheme(darkTheme = false)
                observedSwatches = rememberMaterialYouPreviewSwatches()
                LinkpointTheme(
                    palette = Palettes.MATERIAL_YOU,
                    layout = LayoutPacks.M3_EXPRESSIVE,
                ) {
                    observedThemeScheme = MaterialTheme.colorScheme
                    Text("Material You Live Tokens")
                }
            }
        }
        composeRule.waitForIdle()

        val initialRawDynamic = checkNotNull(observedRawDynamic)
        val initialPrimary = checkNotNull(observedThemeScheme).primary
        val initialSwatchPrimary = observedSwatches[2]
        assertEquals(initialPrimaryArgb, initialRawDynamic.primary.toArgb())
        assertEquals(initialPrimaryArgb, initialSwatchPrimary.toArgb())

        // Unrelated configuration change (orientation flip) with unchanged system color tokens
        // must reuse the cached ColorScheme instance rather than rebuilding it.
        composeRule.runOnUiThread {
            configState = Configuration(configState).apply {
                orientation = if (orientation == Configuration.ORIENTATION_LANDSCAPE) {
                    Configuration.ORIENTATION_PORTRAIT
                } else {
                    Configuration.ORIENTATION_LANDSCAPE
                }
            }
        }
        composeRule.waitForIdle()
        assertSame(
            "Unrelated orientation config change with identical system tokens must not rebuild dynamic ColorScheme",
            initialRawDynamic,
            observedRawDynamic,
        )

        // Same-polarity wallpaper change: uiMode stays identical while live system color resources change.
        val updatedPrimaryArgb = 0xFF2F855A.toInt()
        composeRule.runOnUiThread {
            colorOverrides[android.R.color.system_accent1_500] = 0xFF38A169.toInt()
            colorOverrides[android.R.color.system_accent1_600] = updatedPrimaryArgb
            colorOverrides[android.R.color.system_primary_light] = updatedPrimaryArgb
            colorOverrides[android.R.color.system_accent2_500] = 0xFF319795.toInt()
            colorOverrides[android.R.color.system_accent2_600] = 0xFF2C7A7B.toInt()
            colorOverrides[android.R.color.system_secondary_light] = 0xFF2C7A7B.toInt()
            colorOverrides[android.R.color.system_neutral1_500] = 0xFF68786C.toInt()
            configState = Configuration(configState).apply {
                // Keep uiMode unchanged; bump densityDpi/screenLayout-independent field to simulate
                // a same-polarity Configuration update dispatched on wallpaper change.
                fontScale += 0.01f
            }
        }
        composeRule.waitForIdle()

        val refreshedRawDynamic = checkNotNull(observedRawDynamic)
        val refreshedThemePrimary = checkNotNull(observedThemeScheme).primary
        val refreshedSwatchPrimary = observedSwatches[2]

        assertEquals(updatedPrimaryArgb, refreshedRawDynamic.primary.toArgb())
        assertEquals(updatedPrimaryArgb, refreshedSwatchPrimary.toArgb())
        assertNotEquals(
            "LinkpointTheme primary color must refresh after same-polarity wallpaper update",
            initialPrimary,
            refreshedThemePrimary,
        )
        assertNotEquals(
            "Appearance Studio preview swatches must refresh after same-polarity wallpaper update",
            initialSwatchPrimary,
            refreshedSwatchPrimary,
        )
    }

    @Test
    fun themeStudioDynamicPreviewAndForkedThemeRefreshOnSamePolarityWallpaperAndHighContrastToggle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setLayout(LayoutPacks.M3_EXPRESSIVE.key)
        app.host.setPalette(Palettes.MATERIAL_YOU_KEY)

        val baseContext = composeRule.activity
        val initialPrimaryArgb = 0xFF1E4E8C.toInt()
        val colorOverrides = mutableMapOf(
            android.R.color.system_accent1_500 to 0xFF2B6CB0.toInt(),
            android.R.color.system_accent1_600 to initialPrimaryArgb,
            android.R.color.system_primary_light to initialPrimaryArgb,
            android.R.color.system_accent2_500 to 0xFF4A5568.toInt(),
            android.R.color.system_accent2_600 to 0xFF2D3748.toInt(),
            android.R.color.system_secondary_light to 0xFF2D3748.toInt(),
            android.R.color.system_neutral1_500 to 0xFF718096.toInt(),
        )
        val mutableResources = MutableSystemColorsResources(baseContext.resources, colorOverrides)
        val wrappedContext = object : ContextWrapper(baseContext) {
            override fun getResources(): Resources = mutableResources
        }

        var configState by mutableStateOf(Configuration(baseContext.resources.configuration))
        var highContrastState by mutableStateOf(false)
        var observedScheme: ColorScheme? = null
        var observedExtra: LinkpointColors? = null

        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsStateWithLifecycle()
            val customTheme by app.host.customTheme.collectAsStateWithLifecycle()
            CompositionLocalProvider(
                LocalContext provides wrappedContext,
                LocalConfiguration provides configState,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey(paletteKey),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                    customTheme = customTheme,
                    highContrastOverride = highContrastState,
                ) {
                    observedScheme = MaterialTheme.colorScheme
                    observedExtra = LocalLinkpoint.current
                    AppearanceBottomSheet(host = app.host, onDismiss = {})
                }
            }
        }
        composeRule.waitForIdle()

        // Fork the initial dynamic Material You palette via Theme Studio Save.
        val _ = composeRule.onNodeWithTag("theme_studio_save")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val forkedWallpaperA = checkNotNull(app.host.customTheme.value)

        // Return to live Material You so Theme Studio tracks live wallpaper updates again.
        app.host.setPalette(Palettes.MATERIAL_YOU_KEY)
        composeRule.waitForIdle()

        // Same-polarity wallpaper update: uiMode unchanged, live system color resources change.
        val updatedPrimaryArgb = 0xFF2F855A.toInt()
        composeRule.runOnUiThread {
            colorOverrides[android.R.color.system_accent1_500] = 0xFF38A169.toInt()
            colorOverrides[android.R.color.system_accent1_600] = updatedPrimaryArgb
            colorOverrides[android.R.color.system_primary_light] = updatedPrimaryArgb
            colorOverrides[android.R.color.system_accent2_500] = 0xFF319795.toInt()
            colorOverrides[android.R.color.system_accent2_600] = 0xFF2C7A7B.toInt()
            colorOverrides[android.R.color.system_secondary_light] = 0xFF2C7A7B.toInt()
            colorOverrides[android.R.color.system_neutral1_500] = 0xFF68786C.toInt()
            configState = Configuration(configState).apply {
                fontScale += 0.01f
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("theme_studio_save")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val forkedWallpaperB = checkNotNull(app.host.customTheme.value)

        assertNotEquals(
            "Forked Material You custom theme primary token must refresh on same-polarity wallpaper update",
            forkedWallpaperA.colors["pri"],
            forkedWallpaperB.colors["pri"],
        )

        // Return to live Material You and toggle high-contrast mode on.
        app.host.setPalette(Palettes.MATERIAL_YOU_KEY)
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            highContrastState = true
        }
        composeRule.waitForIdle()

        val hcScheme = checkNotNull(observedScheme)
        val hcExtra = checkNotNull(observedExtra)
        assertTrue(
            "High-contrast LinkpointTheme dynamic ok token must meet WCAG high-contrast 7.0:1 against high-contrast surface",
            ColorContrast.contrastRatio(hcExtra.ok, hcScheme.surface) + 1e-6 >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
        )
        assertTrue(
            "High-contrast LinkpointTheme dynamic warn token must meet WCAG high-contrast 7.0:1 against high-contrast surface",
            ColorContrast.contrastRatio(hcExtra.warn, hcScheme.surface) + 1e-6 >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
        )
        assertTrue(
            "High-contrast LinkpointTheme dynamic info token must meet WCAG high-contrast 7.0:1 against high-contrast surface",
            ColorContrast.contrastRatio(hcExtra.info, hcScheme.surface) + 1e-6 >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
        )

        val _ = composeRule.onNodeWithTag("theme_studio_save")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val forkedHighContrast = checkNotNull(app.host.customTheme.value)

        assertNotEquals(
            "Forked Material You custom theme must update when high-contrast mode is toggled",
            forkedWallpaperB.colors,
            forkedHighContrast.colors,
        )
    }

    @Test
    fun runtimeSystemContrastUpdateRebuildsDynamicColorSchemeWithoutUiModeOrBaseSwatchChange() {
        val baseContext = composeRule.activity
        val uiModeManager = checkNotNull(baseContext.getSystemService(UiModeManager::class.java))
        val shadowUiModeManager = Shadows.shadowOf(uiModeManager)
        val initialPrimaryArgb = 0xFF1E4E8C.toInt()
        val highContrastPrimaryArgb = 0xFF0B2545.toInt()
        val colorOverrides = mutableMapOf(
            android.R.color.system_accent1_500 to 0xFF2B6CB0.toInt(),
            android.R.color.system_accent1_600 to initialPrimaryArgb,
            android.R.color.system_primary_light to initialPrimaryArgb,
            android.R.color.system_accent2_500 to 0xFF4A5568.toInt(),
            android.R.color.system_accent2_600 to 0xFF2D3748.toInt(),
            android.R.color.system_secondary_light to 0xFF2D3748.toInt(),
            android.R.color.system_accent3_500 to 0xFF6B46C1.toInt(),
            android.R.color.system_accent3_600 to 0xFF553C9A.toInt(),
            android.R.color.system_tertiary_light to 0xFF553C9A.toInt(),
            android.R.color.system_neutral1_500 to 0xFF718096.toInt(),
        )
        val mutableResources = MutableSystemColorsResources(baseContext.resources, colorOverrides)
        val wrappedContext = object : ContextWrapper(baseContext) {
            override fun getResources(): Resources = mutableResources
        }

        var observedRawDynamic: ColorScheme? = null
        var observedContrastLevel = -1f
        var observedHighContrast = false
        var observedThemeScheme: ColorScheme? = null
        var observedThemeExtra: LinkpointColors? = null

        shadowUiModeManager.setContrast(0f)
        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalContext provides wrappedContext) {
                    observedContrastLevel = rememberSystemContrastLevel()
                    observedHighContrast = rememberSystemHighContrastEnabled()
                    observedRawDynamic = rememberPlatformDynamicColorScheme(darkTheme = false)
                    LinkpointTheme(
                        palette = Palettes.MATERIAL_YOU,
                        layout = LayoutPacks.M3_EXPRESSIVE,
                    ) {
                        observedThemeScheme = MaterialTheme.colorScheme
                        observedThemeExtra = LocalLinkpoint.current
                        Text("Material You Runtime Contrast")
                    }
                }
            }
            composeRule.waitForIdle()

            val initialRawDynamic = checkNotNull(observedRawDynamic)
            assertEquals(0f, observedContrastLevel, 1e-6f)
            assertFalse(observedHighContrast)
            assertEquals(initialPrimaryArgb, initialRawDynamic.primary.toArgb())

            // Trigger an Android 14+ runtime system contrast change without altering
            // Configuration.uiMode or any base system_*_500 swatches.
            composeRule.runOnUiThread {
                colorOverrides[android.R.color.system_primary_light] = highContrastPrimaryArgb
                shadowUiModeManager.setContrast(1.0f)
            }
            Shadows.shadowOf(baseContext.mainLooper).idle()
            composeRule.waitForIdle()

            val refreshedRawDynamic = checkNotNull(observedRawDynamic)
            assertEquals(1.0f, observedContrastLevel, 1e-6f)
            assertTrue(observedHighContrast)
            assertNotSame(
                "Runtime system contrast change must invalidate cached Material You ColorScheme",
                initialRawDynamic,
                refreshedRawDynamic,
            )
            assertEquals(highContrastPrimaryArgb, refreshedRawDynamic.primary.toArgb())

            val hcScheme = checkNotNull(observedThemeScheme)
            val hcExtra = checkNotNull(observedThemeExtra)
            assertTrue(
                "Runtime high-contrast dynamic ok token must meet WCAG 7.0:1 against surface",
                ColorContrast.contrastRatio(hcExtra.ok, hcScheme.surface) + 1e-6 >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
            )
            assertTrue(
                "Runtime high-contrast dynamic warn token must meet WCAG 7.0:1 against surface",
                ColorContrast.contrastRatio(hcExtra.warn, hcScheme.surface) + 1e-6 >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
            )
            assertTrue(
                "Runtime high-contrast dynamic info token must meet WCAG 7.0:1 against surface",
                ColorContrast.contrastRatio(hcExtra.info, hcScheme.surface) + 1e-6 >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
            )

            // Changing contrast level alone (even with unchanged semantic color tokens) must still rebuild.
            composeRule.runOnUiThread {
                shadowUiModeManager.setContrast(0.5f)
            }
            Shadows.shadowOf(baseContext.mainLooper).idle()
            composeRule.waitForIdle()

            val mediumContrastRawDynamic = checkNotNull(observedRawDynamic)
            assertEquals(0.5f, observedContrastLevel, 1e-6f)
            assertTrue(observedHighContrast)
            assertNotSame(
                "Numeric contrast level change must invalidate cached Material You ColorScheme even when primary token is unchanged",
                refreshedRawDynamic,
                mediumContrastRawDynamic,
            )
        } finally {
            shadowUiModeManager.setContrast(0f)
        }
    }

    @Test
    fun tertiaryAccentTokenUpdateRefreshesDynamicColorSchemeAndPreviewSwatches() {
        val baseContext = composeRule.activity
        val initialTertiaryArgb = 0xFF553C9A.toInt()
        val updatedTertiaryArgb = 0xFFB83280.toInt()
        val colorOverrides = mutableMapOf(
            android.R.color.system_accent1_500 to 0xFF2B6CB0.toInt(),
            android.R.color.system_accent1_600 to 0xFF1E4E8C.toInt(),
            android.R.color.system_primary_light to 0xFF1E4E8C.toInt(),
            android.R.color.system_accent2_500 to 0xFF4A5568.toInt(),
            android.R.color.system_accent2_600 to 0xFF2D3748.toInt(),
            android.R.color.system_secondary_light to 0xFF2D3748.toInt(),
            android.R.color.system_accent3_500 to 0xFF6B46C1.toInt(),
            android.R.color.system_accent3_600 to initialTertiaryArgb,
            android.R.color.system_tertiary_light to initialTertiaryArgb,
            android.R.color.system_neutral1_500 to 0xFF718096.toInt(),
        )
        val mutableResources = MutableSystemColorsResources(baseContext.resources, colorOverrides)
        val wrappedContext = object : ContextWrapper(baseContext) {
            override fun getResources(): Resources = mutableResources
        }

        var configState by mutableStateOf(Configuration(baseContext.resources.configuration))
        var observedRawDynamic: ColorScheme? = null
        var observedSwatches: List<Color> = emptyList()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalContext provides wrappedContext,
                LocalConfiguration provides configState,
            ) {
                observedRawDynamic = rememberPlatformDynamicColorScheme(darkTheme = false)
                observedSwatches = rememberMaterialYouPreviewSwatches()
            }
        }
        composeRule.waitForIdle()

        val initialRawDynamic = checkNotNull(observedRawDynamic)
        val initialSwatchTertiary = observedSwatches[4]
        assertEquals(initialTertiaryArgb, initialRawDynamic.tertiary.toArgb())
        assertEquals(initialTertiaryArgb, initialSwatchTertiary.toArgb())

        // Update only tertiary accent tokens while keeping uiMode, accent1, accent2, neutral1,
        // system_primary_light, and system contrast unchanged.
        composeRule.runOnUiThread {
            colorOverrides[android.R.color.system_accent3_500] = 0xFFD53F8C.toInt()
            colorOverrides[android.R.color.system_accent3_600] = updatedTertiaryArgb
            colorOverrides[android.R.color.system_tertiary_light] = updatedTertiaryArgb
            configState = Configuration(configState).apply {
                fontScale += 0.01f
            }
        }
        composeRule.waitForIdle()

        val refreshedRawDynamic = checkNotNull(observedRawDynamic)
        val refreshedSwatchTertiary = observedSwatches[4]
        assertNotSame(
            "Changing system_accent3_500 must invalidate cached Material You ColorScheme",
            initialRawDynamic,
            refreshedRawDynamic,
        )
        assertEquals(updatedTertiaryArgb, refreshedRawDynamic.tertiary.toArgb())
        assertEquals(updatedTertiaryArgb, refreshedSwatchTertiary.toArgb())
        assertNotEquals(
            "Appearance Studio Material You preview tertiary swatch must refresh when system_accent3_500 changes",
            initialSwatchTertiary,
            refreshedSwatchTertiary,
        )
    }

    @Test
    fun settingsHeroBannerAndSearchSubtitleDisplayDynamicFamilyForMaterialYou() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val dynamicLabel = composeRule.activity.getString(R.string.enum_palette_family_dynamic)
        val metalJewelLabel = composeRule.activity.getString(R.string.enum_palette_family_metal_jewel)
        var observedPanelSubtitles: Map<String, String> = emptyMap()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.MATERIAL_YOU,
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                SettingsHeroBanner(
                    host = app.host,
                    palette = Palettes.MATERIAL_YOU,
                    layout = LayoutPacks.M3_EXPRESSIVE,
                    activeGraphicsLabel = "High",
                )
                val activeGroup = Palettes.MATERIAL_YOU.family()
                val brandSubtitle = "M3 Expressive · Material You · ${composeRule.activity.getString(activeGroup.labelRes)}"
                val (panelSubtitles, _) = settingsPanelSearchText(
                    brandSubtitle = brandSubtitle,
                    graphicsLabel = "High",
                    lovenseSubtitle = "Disabled",
                    advancedSubtitle = "Off",
                    diagnosticsSubtitle = "Ready",
                )
                observedPanelSubtitles = panelSubtitles
            }
        }
        composeRule.waitForIdle()

        assertTrue(
            "SettingsHeroBanner must display Dynamic label for Material You",
            composeRule.onAllNodesWithText(dynamicLabel, substring = true).fetchSemanticsNodes().isNotEmpty(),
        )
        assertTrue(
            "SettingsHeroBanner must not display Metal & Jewel for Material You",
            composeRule.onAllNodesWithText(metalJewelLabel, substring = true).fetchSemanticsNodes().isEmpty(),
        )

        assertTrue(
            "Settings search subtitles must include Dynamic label for Material You",
            observedPanelSubtitles.values.any { it.contains(dynamicLabel) },
        )
        assertFalse(
            "Settings search subtitles must not include Metal & Jewel for Material You",
            observedPanelSubtitles.values.any { it.contains(metalJewelLabel) },
        )
    }

    @Suppress("DEPRECATION")
    private class MutableSystemColorsResources(
        base: Resources,
        private val overrides: Map<Int, Int>,
    ) : Resources(base.assets, base.displayMetrics, base.configuration) {
        override fun getColor(id: Int, theme: Theme?): Int = overrides[id] ?: super.getColor(id, theme)

        @Deprecated("Deprecated in Java")
        override fun getColor(id: Int): Int = overrides[id] ?: super.getColor(id)
    }
}
