package app.linkpoint.viewer.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.ParcelAudioPlayer
import app.linkpoint.viewer.data.TrackJournalEntry
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Compose Robolectric tests verifying:
 * - [QuickPrefsDrawer] keeps everyday essentials visible by default and collapses secondary groups
 *   into accessible 48dp accordions with preserved child test tags when expanded.
 * - [SoundScreen] keeps Voice and Master Mixer expanded by default while collapsing the 7 secondary
 *   panels, and auto-expands & scrolls to [SOUND_NOTIFICATIONS_PANEL_KEY] on deep-link.
 * - Bookmark and recent-track rows render one primary 48dp action button plus one 48dp overflow
 *   trigger opening a `ThemedDropdownMenu` with preserved secondary action test tags.
 */
@RunWith(RobolectricTestRunner::class)
class QuickPrefsAndSoundAccordionsOverflowRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun quickPrefsDrawerKeepsEssentialsVisibleAndCollapsesSecondaryAccordions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val collapsedLabel = app.getString(R.string.world_action_accordion_collapsed)
        val expandedLabel = app.getString(R.string.world_action_accordion_expanded)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                QuickPrefsDrawer(
                    host = host,
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Routine essentials stay visible by default.
        val essentialTags = listOf(
            "quick_routines_section",
            "quick_prefs_privacy_shield",
            "quick_prefs_presence_online",
            "quick_prefs_audio_master_mute",
            "quick_prefs_draw_distance",
            "quick_prefs_hud_layout_settings_row",
        )
        for (tag in essentialTags) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo()
            val _ = node.assertIsDisplayed()
        }

        // Secondary accordions start collapsed with >= 48dp headers and Collapsed stateDescription.
        val accordionTags = listOf(
            "quick_prefs_accordion_lookat_privacy",
            "quick_prefs_accordion_audio_chimes",
            "quick_prefs_accordion_sky_presets",
            "quick_prefs_accordion_graphics_advanced",
            "quick_prefs_accordion_camera_motion",
            "quick_prefs_accordion_touch_input",
            "quick_prefs_accordion_labels",
            "quick_prefs_accordion_parcel",
        )
        for (tag in accordionTags) {
            val header = composeRule.onNodeWithTag(tag)
            val _ = header.performScrollTo()
            val _ = header.assertIsDisplayed()
            val _ = header.assertHeightIsAtLeast(48.dp)
            val _ = header.assert(
                SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsedLabel),
            )
        }

        // Beacons & Highlights is gated behind Developer Mode by default.
        composeRule.onNodeWithTag("quick_prefs_accordion_beacons").assertDoesNotExist()

        // Secondary child controls are hidden while collapsed.
        composeRule.onNodeWithTag("quick_prefs_my_environments").assertDoesNotExist()
        composeRule.onNodeWithTag("quick_prefs_property_lines").assertDoesNotExist()
        composeRule.onNodeWithTag("quick_prefs_highlight_transparent").assertDoesNotExist()

        // Tapping a collapsed header expands it, updates stateDescription, and preserves child tags.
        val parcelHeader = composeRule.onNodeWithTag("quick_prefs_accordion_parcel")
        val _ = parcelHeader.performScrollTo()
        val _ = parcelHeader.performClick()
        composeRule.waitForIdle()

        val _ = parcelHeader.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expandedLabel),
        )
        val propertyLinesToggle = composeRule.onNodeWithTag("quick_prefs_property_lines")
        val _ = propertyLinesToggle.performScrollTo()
        val _ = propertyLinesToggle.assertIsDisplayed()

        // Tapping again collapses the section.
        val _ = parcelHeader.performScrollTo()
        val _ = parcelHeader.performClick()
        composeRule.waitForIdle()

        val _ = parcelHeader.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsedLabel),
        )
        composeRule.onNodeWithTag("quick_prefs_property_lines").assertDoesNotExist()
    }

    @Test
    fun soundScreenCollapsesSecondaryPanelsByDefaultAndDeepLinkExpandsNotifications() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.subViews.select(ScreenSubViewRegistry.SCREEN_SOUND, "mixer")
        host.openSoundTargetKey.value = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SoundScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val list = composeRule.onNodeWithTag("sound_mixer_list")

        // Voice and Master Mixer stay expanded by default.
        val _ = composeRule.onNodeWithTag("voice_controls_sheet").assertIsDisplayed()
        val _ = list.performScrollToNode(hasTestTag("sound_master_slider"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_master_slider").assertIsDisplayed()

        // Secondary world-audio panels start collapsed with collapse toggle buttons exposed.
        val toggleTags = listOf(
            "sound_panel_toggle_parcel_music",
            "sound_panel_toggle_local_3d",
            "sound_panel_toggle_parcel_media",
            "sound_panel_toggle_disk_caches",
        )
        for (toggleTag in toggleTags) {
            val _ = list.performScrollToNode(hasTestTag(toggleTag))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(toggleTag).assertIsDisplayed()
        }

        // UI Sounds, Notifications, and Spoken Readout are deduplicated out of Mixer.
        composeRule.onNodeWithTag("sound_panel_toggle_local_ui_sounds").assertDoesNotExist()
        composeRule.onNodeWithTag("sound_panel_toggle_notifications").assertDoesNotExist()
        composeRule.onNodeWithTag("sound_panel_toggle_spoken_readout").assertDoesNotExist()

        // Secondary bodies are not rendered while collapsed.
        composeRule.onNodeWithTag("sound_music_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("sound_3d_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("sound_ui_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("sound_spoken_readout_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("sound_media_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("sound_clear_sounds_cache").assertDoesNotExist()

        // Deep-link targeting SOUND_NOTIFICATIONS_PANEL_KEY routes to Alerts sub-view.
        host.openSoundTargetKey.value = SOUND_NOTIFICATIONS_PANEL_KEY
        composeRule.waitForIdle()

        assertNull(host.openSoundTargetKey.value)
        org.junit.Assert.assertEquals(
            "alerts",
            host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_SOUND),
        )
        val alertsList = composeRule.onNodeWithTag("sound_alerts_list")
        val privateImSwitchTag = "sound_notif_${BackgroundNotificationChannel.PRIVATE_IM.channelId}_switch"
        val _ = alertsList.performScrollToNode(hasTestTag(privateImSwitchTag))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(privateImSwitchTag).assertIsDisplayed()
        val _ = alertsList.performScrollToNode(hasTestTag("sound_spoken_readout_switch"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_spoken_readout_switch").assertIsDisplayed()
    }

    @Test
    fun soundBookmarksAndRecentTracksUsePrimaryButtonAndOverflowMenu() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.openSoundTargetKey.value = null

        val bookmark = host.parcelAudio.addBookmark(
            label = "Night Lounge",
            url = "https://stream.example.com/night-lounge",
        )
        assertNotNull("Expected bookmark to be added", bookmark)
        val bookmarkId = bookmark!!.id

        val track = TrackJournalEntry(
            id = "track-overflow-test",
            title = "Midnight Grid — Synthwave",
            station = "Night Lounge",
            streamUrl = "https://stream.example.com/night-lounge",
            recordedAtMs = 1_700_000_000_000L,
            parcelName = "Sandbar",
            regionName = "Ahern",
        )

        val trackField = ParcelAudioPlayer::class.java.getDeclaredField("_trackJournal").apply {
            isAccessible = true
        }

        @Suppress("UNCHECKED_CAST")
        val trackFlow = trackField.get(host.parcelAudio) as MutableStateFlow<List<TrackJournalEntry>>
        trackFlow.value = listOf(track)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SoundScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val list = composeRule.onNodeWithTag("sound_mixer_list")

        // Expand Parcel Music Stream panel.
        val _ = list.performScrollToNode(hasTestTag("sound_panel_toggle_parcel_music"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_panel_toggle_parcel_music").performClick()
        composeRule.waitForIdle()

        // Saved bookmarks accordion starts collapsed by default; expand to inspect rows.
        val _ = list.performScrollToNode(hasTestTag("sound_bookmarks_accordion"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sound_bookmark_row_$bookmarkId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("sound_bookmarks_accordion").performClick()
        composeRule.waitForIdle()

        // Bookmark row exposes Play + More (>= 48dp), hiding Rename & Delete inside overflow menu.
        val _ = list.performScrollToNode(hasTestTag("sound_bookmark_row_$bookmarkId"))
        composeRule.waitForIdle()
        val playBtn = composeRule.onNodeWithTag("sound_bookmark_play_$bookmarkId")
        val bookmarkMoreBtn = composeRule.onNodeWithTag("sound_bookmark_more_$bookmarkId")
        val _ = playBtn.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val _ = bookmarkMoreBtn.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("sound_bookmark_rename_$bookmarkId").assertDoesNotExist()
        composeRule.onNodeWithTag("sound_bookmark_delete_$bookmarkId").assertDoesNotExist()

        val _ = bookmarkMoreBtn.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_bookmark_menu_$bookmarkId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sound_bookmark_rename_$bookmarkId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sound_bookmark_delete_$bookmarkId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sound_bookmark_delete_$bookmarkId").performClick()
        composeRule.waitForIdle()
        assertTrue(
            "Expected bookmark to remain until delete confirmation dialog is accepted",
            host.parcelAudio.bookmarks.value.any { it.id == bookmarkId },
        )
        val _ = composeRule.onNodeWithTag("sound_bookmark_delete_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(
            "Expected bookmark to be removed after confirming Delete dialog",
            host.parcelAudio.bookmarks.value.none { it.id == bookmarkId },
        )

        // Recent tracks accordion starts collapsed by default; expand to inspect rows.
        val _ = list.performScrollToNode(hasTestTag("sound_recent_tracks_accordion"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sound_recent_track_copy_${track.id}").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("sound_recent_tracks_accordion").performClick()
        composeRule.waitForIdle()

        // Recent track row exposes Copy + More (>= 48dp), hiding Share & Search inside overflow menu.
        // Scroll the next panel into view so the bottom of the expanded Parcel Music panel is on screen.
        val _ = list.performScrollToNode(hasTestTag("sound_panel_toggle_local_3d"))
        composeRule.waitForIdle()
        val copyBtn = composeRule.onNodeWithTag("sound_recent_track_copy_${track.id}")
        val trackMoreBtn = composeRule.onNodeWithTag("sound_recent_track_more_${track.id}")
        val _ = copyBtn.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val _ = trackMoreBtn.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("sound_recent_track_share_${track.id}").assertDoesNotExist()
        composeRule.onNodeWithTag("sound_recent_track_search_${track.id}").assertDoesNotExist()

        val _ = trackMoreBtn.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_recent_track_menu_${track.id}").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sound_recent_track_share_${track.id}").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sound_recent_track_search_${track.id}").assertIsDisplayed()
    }

    @Test
    fun soundUiSoundsAccordionsCollapseByDefaultAndShowActiveOverrideBadges() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val collapsedLabel = app.getString(R.string.world_action_accordion_collapsed)
        val expandedLabel = app.getString(R.string.world_action_accordion_expanded)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_SOUND, "ui_sounds")
        host.setAudio {
            it.copy(
                uiSoundsOn = true,
                chatSoundsOn = false,
            )
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SoundScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val list = composeRule.onNodeWithTag("sound_ui_sounds_list")
        val accordionTags = listOf(
            "sound_ui_categories_accordion",
            "sound_ui_preview_accordion",
        )
        for (tag in accordionTags) {
            val _ = list.performScrollToNode(hasTestTag(tag))
            composeRule.waitForIdle()
            val header = composeRule.onNodeWithTag(tag)
            val _ = header.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val _ = header.assert(
                SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsedLabel),
            )
        }
        // Active-override badge appears on Categories when a category switch is non-default.
        val _ = list.performScrollToNode(hasTestTag("sound_ui_categories_accordion"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_ui_categories_accordion_override_badge", useUnmergedTree = true)
            .assertIsDisplayed()

        // Expanding reveals child category switches.
        composeRule.onNodeWithTag("sound_category_chat").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("sound_ui_categories_accordion").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_ui_categories_accordion").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expandedLabel),
        )
        val _ = list.performScrollToNode(hasTestTag("sound_category_chat"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_category_chat").assertIsDisplayed()
    }
}
