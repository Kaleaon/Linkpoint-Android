package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import app.linkpoint.feature.settings.R as FeatureSettingsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HudOverlayLayoutPreviewOrientationToggleComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun tappingLandscapeAndPortraitChipsSwitchesPreviewOrientationAndContentDescription() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val viewerStringFallbackNames = setOf(
            "hud_layout_orientation_portrait",
            "hud_layout_orientation_landscape",
            "hud_layout_preview_cd",
        )
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                if (name in viewerStringFallbackNames) {
                    0
                } else {
                    val id = app.resources.getIdentifier(name, "string", app.packageName)
                    if (id != 0) id else FeatureSettingsR.string.hud_layout_padding_preset_none
                }
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
        val sp = app.getSharedPreferences("hud_preview_orientation_toggle_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD))

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        SettingsHudOverlayLayoutPanel(
                            host = host,
                            accentColor = MaterialTheme.colorScheme.primary,
                            collapsible = false,
                            expanded = true,
                            onToggleExpanded = {},
                            collapseToggleTestTag = "test_collapse_hud_layout",
                            onEdit2dHudLayout = null,
                        )
                    }
                }
            }

            val portraitChip = composeRule.onNodeWithTag("settings_hud_layout_preview_orientation_portrait")
            val landscapeChip = composeRule.onNodeWithTag("settings_hud_layout_preview_orientation_landscape")
            val preview = composeRule.onNodeWithTag("settings_hud_layout_preview")

            val _ = portraitChip
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assertIsSelected()
            val _ = landscapeChip
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assertIsNotSelected()
            val _ = preview
                .performScrollTo()
                .assertIsDisplayed()
                .assertContentDescriptionContains("Portrait", substring = true)

            val _ = landscapeChip.performClick()
            composeRule.waitForIdle()

            val _ = landscapeChip.assertIsSelected()
            val _ = portraitChip.assertIsNotSelected()
            val _ = preview.assertContentDescriptionContains("Landscape", substring = true)

            val _ = portraitChip.performClick()
            composeRule.waitForIdle()

            val _ = portraitChip.assertIsSelected()
            val _ = landscapeChip.assertIsNotSelected()
            val _ = preview.assertContentDescriptionContains("Portrait", substring = true)
        } finally {
            host.close()
        }
    }
}
