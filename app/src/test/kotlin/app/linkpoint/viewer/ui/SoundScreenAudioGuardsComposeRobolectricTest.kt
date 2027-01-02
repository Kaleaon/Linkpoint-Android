package app.linkpoint.viewer.ui

import android.content.ActivityNotFoundException
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ParcelMedia
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.UiSoundCategory
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.media.ParcelVideoPlaybackState
import app.linkpoint.viewer.media.ParcelVideoStatus
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class SoundScreenAudioGuardsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun resolveSoundTargetIndexMapsNamedPanelKeys() {
        assertEquals("mixer", resolveSoundTargetSubView(SOUND_VOICE_PANEL_KEY))
        assertEquals("mixer", resolveSoundTargetSubView(SOUND_LOCAL_3D_PANEL_KEY))
        assertEquals("ui_sounds", resolveSoundTargetSubView(SOUND_UI_SOUNDS_PANEL_KEY))
        assertEquals("alerts", resolveSoundTargetSubView(SOUND_NOTIFICATIONS_PANEL_KEY))
        assertNull(resolveSoundTargetSubView("unknown_panel"))

        assertEquals(0, resolveSoundTargetIndex(SOUND_VOICE_PANEL_KEY))
        assertEquals(3, resolveSoundTargetIndex(SOUND_LOCAL_3D_PANEL_KEY))
        assertEquals(0, resolveSoundTargetIndex(SOUND_UI_SOUNDS_PANEL_KEY))
        assertEquals(0, resolveSoundTargetIndex(SOUND_NOTIFICATIONS_PANEL_KEY))
        assertEquals(-1, resolveSoundTargetIndex("unknown_panel"))
    }

    @Test
    fun uiSoundCategorySwitchesDisableWhenUiSoundsOffAndReenableWhenOn() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.openSoundTargetKey.value = SOUND_UI_SOUNDS_PANEL_KEY
        app.host.setAudio {
            it.copy(
                masterMuted = false,
                uiSoundsOn = true,
                chatSoundsOn = true,
                imAndGroupSoundsOn = true,
                inventoryAndCommerceSoundsOn = true,
                worldEventSoundsOn = true,
                cameraAndUiSoundsOn = true,
                uiInteractionSoundsOn = true,
            )
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SoundScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        // Deep-link target key should be consumed and select the UI Sounds sub-view
        assertNull(app.host.openSoundTargetKey.value)
        assertEquals("ui_sounds", app.host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_SOUND))

        val categoryTags = listOf(
            "sound_category_chat",
            "sound_category_im_groups",
            "sound_category_inventory_commerce",
            "sound_category_world_events",
            "sound_category_camera_ui",
        )
        val list = composeRule.onNodeWithTag("sound_ui_sounds_list")

        val _ = list.performScrollToNode(hasTestTag("sound_ui_categories_accordion"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_ui_categories_accordion").performClick()
        composeRule.waitForIdle()

        for (tag in categoryTags) {
            val _ = list.performScrollToNode(hasTestTag(tag))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed().assertIsEnabled()
        }

        // Turning off UI sounds disables all five category switches and interaction cues
        app.host.setAudio { it.copy(uiSoundsOn = false) }
        composeRule.waitForIdle()

        for (tag in categoryTags) {
            val _ = list.performScrollToNode(hasTestTag(tag))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed().assertIsNotEnabled()
        }
        val _ = list.performScrollToNode(hasTestTag("sound_ui_interaction_switch"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_ui_interaction_switch").assertIsNotEnabled()

        // Turning UI sounds back on re-enables all five category switches
        app.host.setAudio { it.copy(uiSoundsOn = true) }
        composeRule.waitForIdle()

        for (tag in categoryTags) {
            val _ = list.performScrollToNode(hasTestTag(tag))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(tag).assertIsEnabled()
        }
    }

    @Test
    fun masterVolumeSliderDisablesWhenMutedAndDeepLinkScrollsToVoiceSheet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.openSoundTargetKey.value = SOUND_VOICE_PANEL_KEY
        app.host.setAudio { it.copy(masterMuted = true, masterVolume = 0.6f) }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SoundScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        assertNull(app.host.openSoundTargetKey.value)
        assertEquals("mixer", app.host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_SOUND))
        val _ = composeRule.onNodeWithTag("voice_controls_sheet").assertIsDisplayed()

        val list = composeRule.onNodeWithTag("sound_mixer_list")
        val _ = list.performScrollToNode(hasTestTag("sound_master_slider"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_master_slider").assertIsNotEnabled()

        app.host.setAudio { it.copy(masterMuted = false) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_master_slider").assertIsEnabled()
    }

    @Test
    fun mixerPreviewChipsRespectCategoryMutePerEventMuteAndCustomUuidOverSilentTone() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val customUuid = UUID.fromString("12345678-1234-4123-8123-123456789abc")
        app.host.openSoundTargetKey.value = SOUND_UI_SOUNDS_PANEL_KEY
        app.host.setNotificationTone(BackgroundNotificationChannel.LOCAL_CHAT, null)
        app.host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, null)
        app.host.setNotificationTone(BackgroundNotificationChannel.INVENTORY_OFFERS, null)
        app.host.setAudio {
            it.copy(
                masterMuted = false,
                uiSoundsOn = true,
                chatSoundsOn = true,
                imAndGroupSoundsOn = true,
                inventoryAndCommerceSoundsOn = true,
                worldEventSoundsOn = true,
                cameraAndUiSoundsOn = true,
                mutedUiSoundEffects = emptySet(),
                customUiSoundUuids = emptyMap(),
            )
        }

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    SoundScreen(host = app.host)
                }
            }
            composeRule.waitForIdle()

            assertEquals("ui_sounds", app.host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_SOUND))
            val list = composeRule.onNodeWithTag("sound_ui_sounds_list")
            val _ = list.performScrollToNode(hasTestTag("sound_ui_preview_accordion"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("sound_ui_preview_accordion").performClick()
            composeRule.waitForIdle()
            val _ = list.performScrollToNode(hasTestTag("sound_test_chat"))
            composeRule.waitForIdle()

            // Muting the Chat category disables sound_test_chat with parent-muted stateDescription
            app.host.setAudio { it.withCategoryEnabled(UiSoundCategory.CHAT, false) }
            composeRule.waitForIdle()
            val chatChip = composeRule.onNodeWithTag("sound_test_chat").assertIsNotEnabled()
            assertEquals(
                app.getString(R.string.sound_ui_source_parent_muted),
                chatChip.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
            )

            // Muting MONEY_INCREASE individually disables sound_test_payment with muted stateDescription
            app.host.setAudio { it.withEffectMuted(UiSoundEffect.MONEY_INCREASE, true) }
            composeRule.waitForIdle()
            val paymentChip = composeRule.onNodeWithTag("sound_test_payment").assertIsNotEnabled()
            assertEquals(
                app.getString(R.string.sound_ui_source_muted),
                paymentChip.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
            )
            // Unmuted sibling in same category remains enabled
            val _ = composeRule.onNodeWithTag("sound_test_offer").assertIsEnabled()

            // Silent PRIVATE_IM tone disables sound_test_im, then valid custom UUID re-enables it
            app.host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, Prefs.NOTIFICATION_TONE_SILENT)
            composeRule.waitForIdle()
            val silentImChip = composeRule.onNodeWithTag("sound_test_im").assertIsNotEnabled()
            assertEquals(
                app.getString(R.string.sound_notif_tone_silent),
                silentImChip.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
            )

            app.host.setAudio { it.withCustomSoundUuid(UiSoundEffect.IM_RECEIVED, customUuid) }
            composeRule.waitForIdle()
            val overriddenImChip = composeRule.onNodeWithTag("sound_test_im").assertIsEnabled()
            assertNull(overriddenImChip.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
        } finally {
            app.host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, null)
        }
    }

    @Test
    fun local3dDeepLinkRoutesToMixerAndAutoExpandsLocal3dPanel() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SOUND, "alerts")
        app.host.openSoundTargetKey.value = SOUND_LOCAL_3D_PANEL_KEY

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SoundScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        assertNull(app.host.openSoundTargetKey.value)
        assertEquals("mixer", app.host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_SOUND))
        val list = composeRule.onNodeWithTag("sound_mixer_list")
        val _ = list.performScrollToNode(hasTestTag("sound_3d_switch"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_3d_switch").assertIsDisplayed()
    }

    @Test
    fun shellSubViewBarSwitchesSoundScreenBetweenMixerUiSoundsAndAlerts() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SOUND, "mixer")
        app.host.openSoundTargetKey.value = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.fillMaxSize()) {
                    SubViewBarHost(
                        host = app.host,
                        screenKey = ScreenSubViewRegistry.SCREEN_SOUND,
                        hideOnLcars = false,
                    )
                    SoundScreen(host = app.host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("sound_screen_tab_mixer").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sound_screen_tab_ui_sounds").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sound_screen_tab_alerts").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sound_mixer_list").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("sound_screen_tab_ui_sounds").performClick()
        composeRule.waitForIdle()
        assertEquals("ui_sounds", app.host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_SOUND))
        val _ = composeRule.onNodeWithTag("sound_ui_sounds_list").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sound_ui_switch").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("sound_screen_tab_alerts").performClick()
        composeRule.waitForIdle()
        assertEquals("alerts", app.host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_SOUND))
        val _ = composeRule.onNodeWithTag("sound_alerts_list").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("sound_screen_tab_mixer").performClick()
        composeRule.waitForIdle()
        assertEquals("mixer", app.host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_SOUND))
        val _ = composeRule.onNodeWithTag("sound_mixer_list").assertIsDisplayed()
    }

    @Test
    fun parcelVideoMuteButtonEmitsDirectionalToggleAudioWithoutButtonTap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousParcelMedia = host.session.parcelMedia.value
        val previousParcelVideoState = host.parcelVideo.state.value
        val mediaId = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val videoUrl = "https://example.invalid/stream.mp4"
        host.subViews.select(ScreenSubViewRegistry.SCREEN_SOUND, "mixer")
        host.openSoundTargetKey.value = null
        setSessionParcelMediaForTest(
            host.session,
            ParcelMedia(
                url = videoUrl,
                mediaId = mediaId,
                autoScale = true,
                type = "video/mp4",
                description = "Parcel Cinema",
                width = 640,
                height = 360,
                loop = true,
            ),
        )
        host.parcelVideo.updateState(
            ParcelVideoPlaybackState(
                mediaId = mediaId,
                url = videoUrl,
                title = "Parcel Cinema",
                status = ParcelVideoStatus.PLAYING,
                isMuted = false,
            ),
        )

        val captured = mutableListOf<UiInteractionSound>()
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                        SoundScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            val list = composeRule.onNodeWithTag("sound_mixer_list")
            val _ = list.performScrollToNode(hasTestTag("sound_panel_toggle_parcel_media"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("sound_panel_toggle_parcel_media").performClick()
            composeRule.waitForIdle()
            val _ = list.performScrollToNode(hasTestTag("sound_media_mute_in_world"))
            composeRule.waitForIdle()

            // Muting emits TOGGLE_OFF without BUTTON_TAP.
            captured.clear()
            val _ = composeRule.onNodeWithTag("sound_media_mute_in_world").performClick()
            composeRule.waitForIdle()
            assertTrue(host.parcelVideo.state.value.isMuted)
            assertEquals(listOf(UiInteractionSound.TOGGLE_OFF), captured)

            // Unmuting emits TOGGLE_ON without BUTTON_TAP.
            captured.clear()
            val _ = composeRule.onNodeWithTag("sound_media_mute_in_world").performClick()
            composeRule.waitForIdle()
            assertFalse(host.parcelVideo.state.value.isMuted)
            assertEquals(listOf(UiInteractionSound.TOGGLE_ON), captured)
        } finally {
            setSessionParcelMediaForTest(host.session, previousParcelMedia)
            host.parcelVideo.updateState(previousParcelVideoState)
        }
    }

    @Test
    fun soundScreenExternalParcelMediaOpenSurfacesLocalizedNoticeWhenNoBrowserAvailable() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousParcelMedia = host.session.parcelMedia.value
        host.subViews.select(ScreenSubViewRegistry.SCREEN_SOUND, "mixer")
        host.openSoundTargetKey.value = null
        setSessionParcelMediaForTest(
            host.session,
            ParcelMedia(
                url = "https://example.com/media/page",
                mediaId = UUID.fromString("44444444-4444-4444-8444-444444444444"),
                autoScale = true,
                type = "text/html",
                description = "Parcel Web Page",
                width = 800,
                height = 600,
                loop = false,
            ),
        )

        try {
            composeRule.setContent {
                val baseContext = LocalContext.current
                val failingContext = object : ContextWrapper(baseContext) {
                    override fun startActivity(intent: Intent?): Unit = throw ActivityNotFoundException("No browser")

                    override fun startActivity(intent: Intent?, options: Bundle?): Unit = throw ActivityNotFoundException("No browser")
                }
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalContext provides failingContext) {
                        SoundScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            val list = composeRule.onNodeWithTag("sound_mixer_list")
            val _ = list.performScrollToNode(hasTestTag("sound_panel_toggle_parcel_media"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("sound_panel_toggle_parcel_media").performClick()
            composeRule.waitForIdle()
            val _ = list.performScrollToNode(hasTestTag("sound_media_open_externally"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("sound_media_open_externally").assertIsDisplayed().performClick()
            composeRule.waitForIdle()

            val _ = list.performScrollToNode(hasTestTag("sound_media_external_open_error"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("sound_media_external_open_error")
                .assertIsDisplayed()
                .assertTextContains(app.getString(R.string.world_sound_external_browser_unavailable))
        } finally {
            setSessionParcelMediaForTest(host.session, previousParcelMedia)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionParcelMediaForTest(
        session: ViewerSession,
        media: ParcelMedia?,
    ) {
        val field = ViewerSession::class.java.getDeclaredField("_parcelMedia")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<ParcelMedia?>).value = media
    }
}
