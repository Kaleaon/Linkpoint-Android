package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Contract tests verifying that Notifications and Connection & Background settings are split
 * into top-level [SettingsScreen] panels, removed from [GraphicsSettingsPanel], and reachable
 * via the [NotificationCenterDrawer] header settings shortcut.
 */
class NotificationsAndConnectionSettingsTest {

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    private fun readAppSource(relPath: String): String = listOf(
        File(relPath),
        File("app", relPath),
        File("feature-settings", relPath),
        File("../feature-settings", relPath),
    ).first { it.exists() }.readText()

    @Test
    fun notificationsAndConnectionPanelsPreserveAllTagsAndUseThemedComponents() {
        val src = readAppSource(
            "src/main/kotlin/app/linkpoint/viewer/ui/NotificationsAndConnectionSettingsSection.kt",
        ) + readAppSource(
            "src/main/kotlin/app/linkpoint/viewer/ui/ConnectionSettingsPanel.kt",
        ) + readAppSource(
            "src/main/kotlin/app/linkpoint/viewer/ui/KeywordAlertsSettingsPanel.kt",
        ) + readAppSource(
            "src/main/kotlin/app/linkpoint/viewer/ui/NotificationsSettingsPanel.kt",
        )
        val requiredTags = listOf(
            "settings_keyword_alerts_panel",
            "settings_keyword_alerts_enabled_toggle",
            "settings_keyword_alerts_input",
            "settings_keyword_alerts_avatar_name_toggle",
            "settings_keyword_alerts_whole_words_toggle",
            "settings_keyword_scope_local",
            "settings_keyword_scope_private_im",
            "settings_keyword_scope_group",
            "settings_keyword_alerts_preview_bubble",
            "settings_notifications_panel",
            "settings_open_sound_notifications_button",
            "settings_connection_panel",
            "settings_auto_reconnect_toggle",
            "settings_notify_incoming_voice_calls_toggle",
            "settings_notify_incoming_voice_calls_channel_button",
            "settings_notify_chat_bubbles_toggle",
            "settings_radar_alert_chat_range_toggle",
            "settings_radar_alert_draw_distance_toggle",
            "settings_radar_alert_region_toggle",
            "settings_radar_alert_local_chat_toggle",
            "settings_radar_alert_toast_toggle",
            "settings_radar_alert_sound_toggle",
            "settings_radar_alert_background_toggle",
            "settings_keep_wifi_on_toggle",
            "settings_web_browser_in_app_all",
            "settings_web_browser_in_app_sl_only",
            "settings_web_browser_system",
            "settings_battery_optimization_row",
        )
        for (tag in requiredTags) {
            assertTrue("Expected testTag '$tag' in NotificationsAndConnectionSettingsSection.kt", tag in src)
        }
        assertTrue("BackgroundNotificationChannel.entries" in src)
        assertTrue("VoiceCallNotifications.ensureChannels" in src)
        assertTrue("VoiceCallNotifications.buildIncomingChannelSettingsIntent" in src)
        assertTrue("SOUND_NOTIFICATIONS_PANEL_KEY" in src)
        assertTrue("ThemedToolPanel" in src)
        assertTrue("ThemedSwitchRow" in src)
        assertTrue("ThemedButton" in src)
        assertTrue("SettingsSectionRole.NOTIFICATIONS" in src)
        assertTrue("SettingsSectionRole.CONNECTIVITY" in src)
        assertFalse("Must not hardcode Color(0x literals", "Color(0x" in src)

        val voiceUiSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue("voice_incoming_silence_button" in voiceUiSrc)
        assertTrue("social_voice_call_silence" in voiceUiSrc)
        assertTrue("isRinging" in voiceUiSrc)
        assertTrue("onSilence" in voiceUiSrc)
    }

    @Test
    fun soundScreenExposesUnifiedFiveChannelNotificationAlertsAndTonesPanel() {
        val soundSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue("SOUND_NOTIFICATIONS_PANEL_KEY" in soundSrc)
        assertTrue("NotificationAlertsAndTonesPanel" in soundSrc)
        assertTrue("RingtoneManager.ACTION_RINGTONE_PICKER" in soundSrc)
        assertTrue("BackgroundNotificationManager.buildChannelSettingsIntent" in soundSrc)
        assertTrue("BackgroundNotificationChannel.PRIVATE_IM" in soundSrc)
        assertTrue("BackgroundNotificationChannel.GROUP_CHAT" in soundSrc)
        assertTrue("BackgroundNotificationChannel.INVENTORY_OFFERS" in soundSrc)
        assertTrue("BackgroundNotificationChannel.WORLD_ALERTS" in soundSrc)
        assertTrue("BackgroundNotificationChannel.LOCAL_CHAT" in soundSrc)
        assertTrue("BackgroundNotificationChannel.RADAR_ALERTS" in soundSrc)
        assertTrue("BackgroundNotificationChannel.KEYWORD_ALERTS" in soundSrc)
        assertTrue("sound_notif_\${channelId}_switch" in soundSrc)
        assertTrue("sound_notif_\${channelId}_choose_tone" in soundSrc)
        assertTrue("sound_notif_\${channelId}_preview" in soundSrc)
        assertTrue("sound_notif_\${channelId}_os_settings" in soundSrc)
        assertTrue("putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)" in soundSrc)
        assertTrue("R.string.sound_notif_tone_silent" in soundSrc)
        assertTrue("previewEnabled = enabled && !isSilent" in soundSrc)
        assertFalse("Must not hardcode Color(0x literals", "Color(0x" in soundSrc)
    }

    @Test
    fun mapPickedNotificationToneUriMapsSilentDefaultAndCustomSelections() {
        val defaultUri = "content://settings/system/notification_sound"
        org.junit.Assert.assertEquals(
            app.linkpoint.viewer.data.Prefs.NOTIFICATION_TONE_SILENT,
            mapPickedNotificationToneUri(pickedUriString = null, defaultUriString = defaultUri),
        )
        org.junit.Assert.assertEquals(
            app.linkpoint.viewer.data.Prefs.NOTIFICATION_TONE_SILENT,
            mapPickedNotificationToneUri(pickedUriString = "   ", defaultUriString = defaultUri),
        )
        org.junit.Assert.assertNull(
            mapPickedNotificationToneUri(pickedUriString = defaultUri, defaultUriString = defaultUri),
        )
        org.junit.Assert.assertEquals(
            "content://media/internal/audio/media/55",
            mapPickedNotificationToneUri(
                pickedUriString = " content://media/internal/audio/media/55 ",
                defaultUriString = defaultUri,
            ),
        )
    }

    @Test
    fun graphicsSettingsPanelContainsZeroNotificationOrConnectivityControls() {
        val graphicsSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        val forbiddenTokens = listOf(
            "settings_auto_reconnect_toggle",
            "settings_notify_private_im_toggle",
            "settings_notify_group_chat_toggle",
            "settings_notify_local_chat_toggle",
            "settings_notify_world_alerts_toggle",
            "settings_keep_wifi_on_toggle",
            "settings_battery_optimization_row",
            "NotificationCategorySettingRow",
            "ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS",
        )
        for (token in forbiddenTokens) {
            assertFalse(
                "GraphicsSettingsSection.kt must not contain '$token'",
                token in graphicsSrc,
            )
        }
        assertTrue(
            "GraphicsSettingsSection.kt must keep Keep 3D World Ready in Background",
            "settings_keep_world_background_toggle" in graphicsSrc,
        )
    }

    @Test
    fun notificationCenterDrawerAndNavigationWireShortcutToNotificationsPanel() {
        val drawerSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue("onOpenNotificationSettings" in drawerSrc)
        assertTrue("notification_drawer_settings" in drawerSrc)
        assertTrue("LinkpointIcons.Nav.Settings" in drawerSrc)

        val rootSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue("onOpenNotificationSettings = onOpenSettings" in rootSrc)
        assertTrue("onOpenSettings = {" in rootSrc)
        assertTrue("host.closeNotificationDrawer()" in rootSrc)
        assertTrue("host.openSettingsTargetKey.value = SETTINGS_NOTIFICATIONS_PANEL_KEY" in rootSrc)
        assertTrue("host.openSettingsRequested.value = true" in rootSrc)

        val moreSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue("item(key = SETTINGS_NOTIFICATIONS_PANEL_KEY)" in moreSrc)
        assertTrue("NotificationsSettingsPanel(" in moreSrc)
        assertTrue("item(key = SETTINGS_CONNECTION_PANEL_KEY)" in moreSrc)
        assertTrue("ConnectionSettingsPanel(" in moreSrc)
        assertTrue("rememberLazyListState()" in moreSrc)
        assertTrue("host.openSettingsTargetKey.collectAsStateWithLifecycle()" in moreSrc)
        assertTrue("animateScrollToItem" in moreSrc)
    }
}
