package app.linkpoint.viewer.ui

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

    private fun readAppSource(relPath: String): String = listOf(File(relPath), File("app", relPath)).first { it.exists() }.readText()

    @Test
    fun notificationsAndConnectionPanelsPreserveAllTagsAndUseThemedComponents() {
        val src = readAppSource(
            "src/main/kotlin/app/linkpoint/viewer/ui/NotificationsAndConnectionSettingsSection.kt",
        )
        val requiredTags = listOf(
            "settings_notifications_panel",
            "settings_connection_panel",
            "settings_auto_reconnect_toggle",
            "settings_notify_incoming_voice_calls_toggle",
            "settings_notify_incoming_voice_calls_channel_button",
            "settings_notify_private_im_toggle",
            "settings_notify_private_im_channel_button",
            "settings_notify_group_chat_toggle",
            "settings_notify_group_chat_channel_button",
            "settings_notify_local_chat_toggle",
            "settings_notify_local_chat_channel_button",
            "settings_notify_world_alerts_toggle",
            "settings_notify_world_alerts_channel_button",
            "settings_notify_chat_bubbles_toggle",
            "settings_keep_wifi_on_toggle",
            "settings_battery_optimization_row",
        )
        for (tag in requiredTags) {
            assertTrue("Expected testTag '$tag' in NotificationsAndConnectionSettingsSection.kt", src.contains(tag))
        }
        assertTrue(src.contains("TOTAL_NOTIFICATION_CHANNELS = 5"))
        assertTrue(src.contains("VoiceCallNotifications.ensureChannels"))
        assertTrue(src.contains("VoiceCallNotifications.buildIncomingChannelSettingsIntent"))
        assertTrue(src.contains("ThemedToolPanel"))
        assertTrue(src.contains("ThemedSwitchRow"))
        assertTrue(src.contains("ThemedButton"))
        assertTrue(src.contains("SettingsSectionRole.NOTIFICATIONS"))
        assertTrue(src.contains("SettingsSectionRole.CONNECTIVITY"))
        assertFalse("Must not hardcode Color(0x literals", src.contains("Color(0x"))

        val voiceUiSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/VoiceUi.kt")
        assertTrue(voiceUiSrc.contains("voice_incoming_silence_button"))
        assertTrue(voiceUiSrc.contains("social_voice_call_silence"))
        assertTrue(voiceUiSrc.contains("isRinging"))
        assertTrue(voiceUiSrc.contains("onSilence"))
    }

    @Test
    fun graphicsSettingsPanelContainsZeroNotificationOrConnectivityControls() {
        val graphicsSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/GraphicsSettingsSection.kt")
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
                graphicsSrc.contains(token),
            )
        }
        assertTrue(
            "GraphicsSettingsSection.kt must keep Keep 3D World Ready in Background",
            graphicsSrc.contains("settings_keep_world_background_toggle"),
        )
    }

    @Test
    fun notificationCenterDrawerAndNavigationWireShortcutToNotificationsPanel() {
        val drawerSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/NotificationCenterUi.kt")
        assertTrue(drawerSrc.contains("onOpenNotificationSettings"))
        assertTrue(drawerSrc.contains("notification_drawer_settings"))
        assertTrue(drawerSrc.contains("Icons.Filled.Settings"))

        val rootSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt")
        assertTrue(rootSrc.contains("onOpenNotificationSettings = {"))
        assertTrue(rootSrc.contains("host.closeNotificationDrawer()"))
        assertTrue(rootSrc.contains("host.openSettingsTargetKey.value = SETTINGS_NOTIFICATIONS_PANEL_KEY"))
        assertTrue(rootSrc.contains("host.openSettingsRequested.value = true"))

        val moreSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/MoreScreens.kt")
        assertTrue(moreSrc.contains("item(key = SETTINGS_NOTIFICATIONS_PANEL_KEY)"))
        assertTrue(moreSrc.contains("NotificationsSettingsPanel("))
        assertTrue(moreSrc.contains("item(key = SETTINGS_CONNECTION_PANEL_KEY)"))
        assertTrue(moreSrc.contains("ConnectionSettingsPanel("))
        assertTrue(moreSrc.contains("rememberLazyListState()"))
        assertTrue(moreSrc.contains("host.openSettingsTargetKey.collectAsState()"))
        assertTrue(moreSrc.contains("animateScrollToItem"))
    }
}
