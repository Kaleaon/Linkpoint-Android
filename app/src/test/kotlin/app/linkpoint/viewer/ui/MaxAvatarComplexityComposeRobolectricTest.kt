package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceHardwareProfile
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.QuickPrefsLayoutSettings
import app.linkpoint.viewer.data.QuickPrefsPinnedControl
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.updateQuickPrefsLayoutSettings
import app.linkpoint.viewer.world.RenderSettingBounds
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MaxAvatarComplexityComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun createHostForTier(
        prefsName: String,
        tier: DeviceTier,
    ): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp, DeviceTierDefaults.forTier(tier)))
        val _ = createdHosts.add(host)
        runBlocking<Unit> {
            host.renderBackendProbeJob?.join()
        }
        host._deviceHardwareProfile.value = DeviceHardwareProfile(isLowRamDevice = tier == DeviceTier.CONSTRAINED)
        return host
    }

    @Test
    fun graphicsSettingsArcSliderSupportsUnlimitedStopAndMin15k() {
        val host = createHostForTier("arc_settings_standard", DeviceTier.STANDARD)
        host.setMaxAvatarComplexity(RenderSettingBounds.MAX_AVATAR_COMPLEXITY_UNLIMITED)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                }
            }
        }
        composeRule.waitForIdle()

        val meshTab = composeRule.onNodeWithTag("settings_graphics_tab_mesh_avatars")
        val _ = meshTab.performScrollTo()
        val _ = meshTab.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = meshTab.assertIsSelected()

        val arcSlider = composeRule.onNodeWithTag("settings_arc_slider")
        val _ = arcSlider.performScrollTo()
        val _ = arcSlider.assertRangeInfoEquals(
            ProgressBarRangeInfo(
                current = MAX_AVATAR_COMPLEXITY_SLIDER_MAX,
                range = MAX_AVATAR_COMPLEXITY_SLIDER_MIN..MAX_AVATAR_COMPLEXITY_SLIDER_MAX,
                steps = 0,
            ),
        )
        assertTrue(composeRule.onAllNodesWithText("Unlimited").fetchSemanticsNodes().isNotEmpty())
        composeRule.onNodeWithText("0 ARC", substring = true).assertDoesNotExist()

        val _ = arcSlider.performSemanticsAction(SemanticsActions.SetProgress) { setProgress ->
            val _ = setProgress(MAX_AVATAR_COMPLEXITY_SLIDER_MIN)
        }
        composeRule.waitForIdle()
        assertEquals(RenderSettingBounds.MIN_MAX_AVATAR_COMPLEXITY, host.maxAvatarComplexity.value)
        val _ = composeRule.onNodeWithText("15000 ARC").assertExists()

        val _ = arcSlider.performSemanticsAction(SemanticsActions.SetProgress) { setProgress ->
            val _ = setProgress(MAX_AVATAR_COMPLEXITY_SLIDER_MAX)
        }
        composeRule.waitForIdle()
        assertEquals(RenderSettingBounds.MAX_AVATAR_COMPLEXITY_UNLIMITED, host.maxAvatarComplexity.value)
        composeRule.onNodeWithText("0 ARC", substring = true).assertDoesNotExist()
    }

    @Test
    fun graphicsSettingsArcSliderFormatsConstrainedActiveCapForUnlimitedUserSetting() {
        val host = createHostForTier("arc_settings_constrained", DeviceTier.CONSTRAINED)
        host.setMaxAvatarComplexity(RenderSettingBounds.MAX_AVATAR_COMPLEXITY_UNLIMITED)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                }
            }
        }
        composeRule.waitForIdle()

        val meshTab = composeRule.onNodeWithTag("settings_graphics_tab_mesh_avatars")
        val _ = meshTab.performScrollTo()
        val _ = meshTab.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = meshTab.assertIsSelected()

        val arcSlider = composeRule.onNodeWithTag("settings_arc_slider")
        val _ = arcSlider.performScrollTo()
        val _ = composeRule.onNodeWithTag("settings_arc_governor_badge").assertExists()
        val _ = composeRule.onNodeWithText("Unlimited (active 35000 ARC)").assertExists()
        composeRule.onNodeWithText("0 ARC", substring = true).assertDoesNotExist()
    }

    @Test
    fun quickPrefsDrawerArcSummaryAndSliderFormatUnlimitedAndMin15k() {
        val host = createHostForTier("arc_quick_prefs_drawer", DeviceTier.STANDARD)
        host.setMaxAvatarComplexity(RenderSettingBounds.MAX_AVATAR_COMPLEXITY_UNLIMITED)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                QuickPrefsDrawer(
                    host = host,
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        val accordion = composeRule.onNodeWithTag("quick_prefs_accordion_graphics_advanced")
        val _ = accordion.performScrollTo()
        val _ = accordion.assertTextContains("Unlimited", substring = true)
        composeRule.onNodeWithText("0k ARC", substring = true).assertDoesNotExist()

        val _ = accordion.performClick()
        composeRule.waitForIdle()

        val slider = composeRule.onNodeWithTag("quick_prefs_max_complexity")
        val _ = slider.performScrollTo()
        val _ = slider.assertRangeInfoEquals(
            ProgressBarRangeInfo(
                current = MAX_AVATAR_COMPLEXITY_SLIDER_MAX,
                range = MAX_AVATAR_COMPLEXITY_SLIDER_MIN..MAX_AVATAR_COMPLEXITY_SLIDER_MAX,
                steps = 0,
            ),
        )
        composeRule.onNodeWithText("0k ARC", substring = true).assertDoesNotExist()

        val _ = slider.performSemanticsAction(SemanticsActions.SetProgress) { setProgress ->
            val _ = setProgress(MAX_AVATAR_COMPLEXITY_SLIDER_MIN)
        }
        composeRule.waitForIdle()
        assertEquals(RenderSettingBounds.MIN_MAX_AVATAR_COMPLEXITY, host.maxAvatarComplexity.value)
        assertTrue(composeRule.onAllNodesWithText("15k ARC", substring = true).fetchSemanticsNodes().isNotEmpty())

        val _ = slider.performSemanticsAction(SemanticsActions.SetProgress) { setProgress ->
            val _ = setProgress(MAX_AVATAR_COMPLEXITY_SLIDER_MAX)
        }
        composeRule.waitForIdle()
        assertEquals(RenderSettingBounds.MAX_AVATAR_COMPLEXITY_UNLIMITED, host.maxAvatarComplexity.value)
        composeRule.onNodeWithText("0k ARC", substring = true).assertDoesNotExist()
    }

    @Test
    fun pinnedQuickPrefsMaxAvatarComplexityShowsUnlimitedByDefaultAndClampsCustomMax() {
        val host = createHostForTier("arc_quick_prefs_pinned", DeviceTier.STANDARD)
        host.setMaxAvatarComplexity(RenderSettingBounds.MAX_AVATAR_COMPLEXITY_UNLIMITED)
        host.updateQuickPrefsLayoutSettings {
            QuickPrefsLayoutSettings.DEFAULT.copy(
                pinnedControls = listOf(
                    QuickPrefsPinnedControl(id = "max_avatar_complexity", prefKey = "max_avatar_complexity"),
                ),
            )
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                QuickPrefsDrawer(
                    host = host,
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        val pinnedSlider = composeRule.onNodeWithTag("quick_prefs_pinned_max_avatar_complexity")
        val _ = pinnedSlider.performScrollTo()
        val _ = pinnedSlider.assertRangeInfoEquals(
            ProgressBarRangeInfo(
                current = MAX_AVATAR_COMPLEXITY_SLIDER_MAX,
                range = MAX_AVATAR_COMPLEXITY_SLIDER_MIN..MAX_AVATAR_COMPLEXITY_SLIDER_MAX,
                steps = 0,
            ),
        )
        assertTrue(composeRule.onAllNodesWithText("Unlimited").fetchSemanticsNodes().isNotEmpty())
        composeRule.onNodeWithText("20k ARC").assertDoesNotExist()

        // Narrow customMax below 355_000f: coerced value stays within custom range and formats numerically.
        composeRule.runOnUiThread {
            host.updateQuickPrefsLayoutSettings {
                QuickPrefsLayoutSettings.DEFAULT.copy(
                    pinnedControls = listOf(
                        QuickPrefsPinnedControl(
                            id = "max_avatar_complexity",
                            prefKey = "max_avatar_complexity",
                            customMin = 25_000f,
                            customMax = 250_000f,
                        ),
                    ),
                )
            }
        }
        composeRule.waitForIdle()

        val _ = pinnedSlider.performScrollTo()
        val _ = pinnedSlider.assertRangeInfoEquals(
            ProgressBarRangeInfo(
                current = 250_000f,
                range = 25_000f..250_000f,
                steps = 0,
            ),
        )
        val _ = composeRule.onNodeWithText("250k ARC").assertExists()
    }
}
