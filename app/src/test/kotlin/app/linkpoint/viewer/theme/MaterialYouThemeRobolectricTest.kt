package app.linkpoint.viewer.theme

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.BubbleChatActivity
import app.linkpoint.viewer.MainActivity
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ui.AppearanceBottomSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
class MaterialYouThemeRobolectricTest {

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
            val paletteKey by app.host.palette.collectAsState()
            val customTheme by app.host.customTheme.collectAsState()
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
    }
}
