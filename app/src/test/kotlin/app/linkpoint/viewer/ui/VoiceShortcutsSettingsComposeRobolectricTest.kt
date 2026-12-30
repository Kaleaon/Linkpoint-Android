package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.VoiceShortcutsSyncSummary
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.family
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VoiceShortcutsSettingsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun voiceShortcutsPanelTogglesPersistAndSyncNowUpdatesSummary() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setVoiceShortcutsSyncEnabled(true)
        app.host.setVoiceShortcutsConfirmRoutines(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    VoiceShortcutsSettingsPanel(
                        host = app.host,
                        presetGroup = Palettes.ALL.first().family(),
                        collapsible = false,
                        expanded = true,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag(SETTINGS_VOICE_SHORTCUTS_PANEL_KEY).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Teleport Home").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Mute Voice").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Online Friends").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Upload Texture").performScrollTo().assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("settings_voice_shortcuts_sync_now_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertNotNull(app.host.voiceShortcutsSyncSummary.value.lastSyncedAtMs)

        val _ = composeRule.onNodeWithTag("settings_voice_shortcuts_confirm_routines_switch")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertFalse(app.host.voiceShortcutsConfirmRoutines.value)

        val _ = composeRule.onNodeWithTag("settings_voice_shortcuts_sync_dynamic_switch")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertFalse(app.host.voiceShortcutsSyncEnabled.value)
        val _ = composeRule.onNodeWithTag("settings_voice_shortcuts_paused_message")
            .performScrollTo()
            .assertIsDisplayed()

        val reloaded = Prefs(app)
        assertFalse(reloaded.voiceShortcutsSyncEnabled)
        assertFalse(reloaded.voiceShortcutsConfirmRoutines)
    }

    @Test
    fun voiceShortcutsContentDisplaysSyncedItemsBadgesAndCapturesScreenshot() {
        val fixedNowMs = 1_750_000_000_000L
        var confirmRoutines by mutableStateOf(true)
        var syncEnabled by mutableStateOf(true)
        var syncClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp),
                ) {
                    VoiceShortcutsSettingsContent(
                        presetGroup = Palettes.ALL.first().family(),
                        syncEnabled = syncEnabled,
                        confirmRoutines = confirmRoutines,
                        summary = VoiceShortcutsSyncSummary(
                            staticCount = 4,
                            dynamicCount = 5,
                            syncedRoutineIds = listOf("morning_check_in"),
                            syncedLandmarkNames = listOf("Sky Plaza"),
                            lastSyncedAtMs = fixedNowMs - 5_000L,
                        ),
                        syncedRoutines = listOf(
                            VoiceShortcutSyncedItemPreview(
                                id = "routine:morning_check_in",
                                title = "Morning Check-In",
                                isRoutine = true,
                            ),
                        ),
                        syncedLandmarks = listOf(
                            VoiceShortcutSyncedItemPreview(
                                id = "landmark:0:Sky Plaza",
                                title = "Sky Plaza",
                                isRoutine = false,
                            ),
                        ),
                        onSyncEnabledChange = { syncEnabled = it },
                        onConfirmRoutinesChange = { confirmRoutines = it },
                        onSyncNow = { syncClicks++ },
                        collapsible = false,
                        expanded = true,
                        nowMs = fixedNowMs,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithText("Morning Check-In").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Ask first").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Sky Plaza").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Landmark").assertIsDisplayed()

        val screenshotFile = File("/tmp/voice_shortcuts_settings.png")
        val _ = runCatching {
            val bitmap = composeRule.onNodeWithTag(SETTINGS_VOICE_SHORTCUTS_PANEL_KEY)
                .captureToImage()
                .asAndroidBitmap()
            screenshotFile.outputStream().use { out ->
                val _ = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }

        val _ = composeRule.onNodeWithTag("settings_voice_shortcuts_sync_now_button")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertTrue(syncClicks == 1)
    }
}
