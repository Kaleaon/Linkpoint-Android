package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LoginTopBarAudioOptOutComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun singleRowModalTriggersEmitZeroButtonTapAndProxySheetEmitsOnlyDrawerOpen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val captured = mutableListOf<UiInteractionSound>()
        var languageOpened = 0
        var appearanceOpened = 0
        var settingsOpened = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    LoginTopBar(
                        host = host,
                        maxWidth = 640.dp,
                        wrapTopBar = false,
                        paletteKey = Palettes.ALL.first().key,
                        layoutKey = LayoutPacks.DEFAULT.key,
                        appLanguageTag = "",
                        onOpenLanguagePicker = { languageOpened++ },
                        onOpenAppearance = { appearanceOpened++ },
                        onOpenSettings = { settingsOpened++ },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // login_language_button suppresses BUTTON_TAP.
        captured.clear()
        val _ = composeRule.onNodeWithTag("login_language_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, languageOpened)
        assertEquals(emptyList<UiInteractionSound>(), captured)

        // login_appearance_button suppresses BUTTON_TAP.
        captured.clear()
        val _ = composeRule.onNodeWithTag("login_appearance_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, appearanceOpened)
        assertEquals(emptyList<UiInteractionSound>(), captured)

        // login_settings_button suppresses BUTTON_TAP.
        captured.clear()
        val _ = composeRule.onNodeWithTag("login_settings_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, settingsOpened)
        assertEquals(emptyList<UiInteractionSound>(), captured)

        // login_proxy_button opens ProxySettingsSheet with only DRAWER_OPEN (zero BUTTON_TAP).
        captured.clear()
        val _ = composeRule.onNodeWithTag("login_proxy_button").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
    }

    @Test
    fun wrappedLayoutModalTriggersSuppressButtonTapAndWiredLanguageSheetEmitsOnlyDrawerOpen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val captured = mutableListOf<UiInteractionSound>()
        var showLanguageSheet by mutableStateOf(false)
        var appearanceOpened = 0
        var settingsOpened = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    LoginTopBar(
                        host = host,
                        maxWidth = 360.dp,
                        wrapTopBar = true,
                        paletteKey = Palettes.ALL.first().key,
                        layoutKey = LayoutPacks.DEFAULT.key,
                        appLanguageTag = "",
                        onOpenLanguagePicker = { showLanguageSheet = true },
                        onOpenAppearance = { appearanceOpened++ },
                        onOpenSettings = { settingsOpened++ },
                    )
                    if (showLanguageSheet) {
                        LanguagePickerSheet(
                            host = host,
                            onDismiss = { showLanguageSheet = false },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // login_appearance_button and login_settings_button suppress BUTTON_TAP in wrapped FlowRow layout.
        captured.clear()
        val _ = composeRule.onNodeWithTag("login_appearance_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, appearanceOpened)
        assertEquals(emptyList<UiInteractionSound>(), captured)

        captured.clear()
        val _ = composeRule.onNodeWithTag("login_settings_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, settingsOpened)
        assertEquals(emptyList<UiInteractionSound>(), captured)

        // login_language_button opens LanguagePickerSheet with only DRAWER_OPEN (zero BUTTON_TAP).
        captured.clear()
        val _ = composeRule.onNodeWithTag("login_language_button").performClick()
        composeRule.waitForIdle()
        assertTrue(showLanguageSheet)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
    }

    @Test
    fun masterMuteButtonStillTogglesMasterMuteAndEmitsToggleAudio() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val initialMuted = host.audioSettings.value.masterMuted
        val captured = mutableListOf<UiInteractionSound>()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                        LoginTopBar(
                            host = host,
                            maxWidth = 640.dp,
                            wrapTopBar = false,
                            paletteKey = Palettes.ALL.first().key,
                            layoutKey = LayoutPacks.DEFAULT.key,
                            appLanguageTag = "",
                            onOpenLanguagePicker = {},
                            onOpenAppearance = {},
                            onOpenSettings = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            captured.clear()
            val _ = composeRule.onNodeWithTag("login_master_mute_button").performClick()
            composeRule.waitForIdle()

            val toggledMuted = host.audioSettings.value.masterMuted
            assertNotEquals(initialMuted, toggledMuted)
            val expectedSound = if (toggledMuted) {
                UiInteractionSound.TOGGLE_OFF
            } else {
                UiInteractionSound.TOGGLE_ON
            }
            assertEquals(listOf(expectedSound), captured)
        } finally {
            if (host.audioSettings.value.masterMuted != initialMuted) {
                host.toggleMasterMute()
            }
        }
    }
}
