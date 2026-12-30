package app.linkpoint.viewer.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.AndroidBackgroundNotificationPoster
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.NotificationChannelRotationCoordinator
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.backgroundNotificationChannelConfigProvider
import app.linkpoint.viewer.calendar.EventReminderNotification
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SettingsBackupCodec
import app.linkpoint.viewer.data.SettingsBackupParseResult
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.appUpdatesChannelRevision
import app.linkpoint.viewer.data.dndOverrideLostChannelIds
import app.linkpoint.viewer.data.importSettingsBackup
import app.linkpoint.viewer.data.incomingVoiceCallChannelRevision
import app.linkpoint.viewer.data.missedVoiceCallChannelRevision
import app.linkpoint.viewer.data.notificationChannelRevision
import app.linkpoint.viewer.data.notifyRadarImportanceMigrated
import app.linkpoint.viewer.data.resetSettingsCategories
import app.linkpoint.viewer.data.restoreSettingsRollback
import app.linkpoint.viewer.data.setDndOverrideLostChannelIds
import app.linkpoint.viewer.data.setNotificationChannelRevision
import app.linkpoint.viewer.data.setNotificationToneUri
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.NotificationAlertsAndTonesPanel
import app.linkpoint.viewer.update.UpdateNotifications
import app.linkpoint.viewer.voice.VoiceCallNotifications
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ChannelRotationDndTrackingRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: TestLinkpointApp
    private lateinit var nm: NotificationManager

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        nm = app.getSystemService(NotificationManager::class.java)!!
        for (channel in nm.notificationChannels.orEmpty()) {
            nm.deleteNotificationChannel(channel.id)
        }
        VoiceCallNotifications.clearTrackedNotificationsForTest()
        UpdateNotifications.activeRelease = null
    }

    private fun createHost(name: String): ViewerHost {
        val sp = app.getSharedPreferences("${name}_${System.nanoTime()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp)
        return ViewerHost(app = app, prefs = prefs, bugReporter = AutoBugReporter(app, prefs))
    }

    private fun setChannelBypassDnd(channelId: String, bypass: Boolean) {
        val channel = nm.getNotificationChannel(channelId)
        assertNotNull("Expected notification channel $channelId to exist", channel)
        channel!!.setBypassDnd(bypass)
        nm.createNotificationChannel(channel)
    }

    private fun ensureAllVoiceAndUpdateChannels(host: ViewerHost) {
        runBlocking { host.backgroundNotifications.awaitInitialChannelRegistration() }
        VoiceCallNotifications.ensureChannels(app, nm)
        val incomingRev = host.incomingVoiceCallChannelRevision.value
            .coerceAtLeast(VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
        val missedRev = host.missedVoiceCallChannelRevision.value
            .coerceAtLeast(VoiceCallNotifications.DEFAULT_MISSED_CALL_CHANNEL_REVISION)
        if (nm.getNotificationChannel(VoiceCallNotifications.incomingCallChannelId(incomingRev, isVipCaller = true)) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    VoiceCallNotifications.incomingCallChannelId(incomingRev, isVipCaller = true),
                    "VIP Incoming Voice Calls",
                    NotificationManager.IMPORTANCE_HIGH,
                ),
            )
        }
        if (nm.getNotificationChannel(VoiceCallNotifications.missedCallChannelId(missedRev, isVipCaller = true)) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    VoiceCallNotifications.missedCallChannelId(missedRev, isVipCaller = true),
                    "VIP Missed Voice Calls",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        }
        UpdateNotifications.ensureChannel(app)
    }

    @Test
    fun backgroundRotationDoesNotReportSuccessWhenRevisionPersistenceFails() {
        val delegate = app.getSharedPreferences("rotation_failure", Context.MODE_PRIVATE)
        var failWrites = false
        val prefs = Prefs(object : SharedPreferences by delegate {
            override fun edit(): SharedPreferences.Editor {
                check(!failWrites) { "Revision persistence failed" }
                return delegate.edit()
            }
        })
        failWrites = true
        val failure = assertThrows(IllegalStateException::class.java) {
            val _ = NotificationChannelRotationCoordinator.rotateBackgroundChannel(
                context = app,
                prefs = prefs,
                channel = BackgroundNotificationChannel.RADAR_ALERTS,
                previousRevision = 1,
                toneUri = null,
                rotateChannel = { _, _, _, _ -> },
            )
        }
        assertEquals("Revision persistence failed", failure.message)
    }

    @Test
    fun interactiveToneSettersRecordLostDndOverridesForStandardAndVipChannelsOnlyWhenBypassEnabled() {
        val host = createHost("interactive_dnd_tracking")
        try {
            ensureAllVoiceAndUpdateChannels(host)

            setChannelBypassDnd(BackgroundNotificationChannel.VIP_FRIEND_IM.versionedChannelId(1), true)
            setChannelBypassDnd(BackgroundNotificationChannel.PRIVATE_IM.versionedChannelId(1), false)
            setChannelBypassDnd(VoiceCallNotifications.incomingCallChannelId(2, isVipCaller = false), true)
            setChannelBypassDnd(VoiceCallNotifications.incomingCallChannelId(2, isVipCaller = true), true)
            setChannelBypassDnd(VoiceCallNotifications.missedCallChannelId(1, isVipCaller = false), false)
            setChannelBypassDnd(VoiceCallNotifications.missedCallChannelId(1, isVipCaller = true), true)
            setChannelBypassDnd(UpdateNotifications.channelId(1), true)

            host.setNotificationTone(BackgroundNotificationChannel.VIP_FRIEND_IM, Prefs.NOTIFICATION_TONE_SILENT)
            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, Prefs.NOTIFICATION_TONE_SILENT)
            host.setIncomingVoiceCallRingtone(Prefs.NOTIFICATION_TONE_SILENT)
            host.setMissedVoiceCallTone(Prefs.NOTIFICATION_TONE_SILENT)
            host.setAppUpdatesTone(Prefs.NOTIFICATION_TONE_SILENT)
            runBlocking { host.awaitPendingToneRotations() }

            val expectedLost = setOf(
                BackgroundNotificationChannel.VIP_FRIEND_IM.channelId,
                Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID,
                Prefs.VIP_INCOMING_VOICE_CALL_TONE_CHANNEL_ID,
                Prefs.VIP_MISSED_VOICE_CALL_TONE_CHANNEL_ID,
                Prefs.APP_UPDATES_TONE_CHANNEL_ID,
            )
            assertEquals(expectedLost, host.prefs.dndOverrideLostChannelIds())
            assertEquals(expectedLost, host.dndOverrideLostChannelIds.value)
        } finally {
            host.close()
        }
    }

    @Test
    fun noOpInteractiveToneSettersDoNotRotateOrRecordDndLoss() {
        val host = createHost("interactive_noop_dnd_tracking")
        try {
            ensureAllVoiceAndUpdateChannels(host)

            setChannelBypassDnd(BackgroundNotificationChannel.VIP_FRIEND_IM.versionedChannelId(1), true)
            setChannelBypassDnd(VoiceCallNotifications.incomingCallChannelId(2, isVipCaller = false), true)
            setChannelBypassDnd(VoiceCallNotifications.incomingCallChannelId(2, isVipCaller = true), true)
            setChannelBypassDnd(VoiceCallNotifications.missedCallChannelId(1, isVipCaller = false), true)
            setChannelBypassDnd(VoiceCallNotifications.missedCallChannelId(1, isVipCaller = true), true)
            setChannelBypassDnd(UpdateNotifications.channelId(1), true)

            // Default tone (null) already matches the initial OS channel sounds.
            host.setNotificationTone(BackgroundNotificationChannel.VIP_FRIEND_IM, null)
            host.setIncomingVoiceCallRingtone(null)
            host.setMissedVoiceCallTone(null)
            host.setAppUpdatesTone(null)
            runBlocking { host.awaitPendingToneRotations() }

            assertEquals(1, host.notificationChannelRevisions.value[BackgroundNotificationChannel.VIP_FRIEND_IM])
            assertEquals(2, host.incomingVoiceCallChannelRevision.value)
            assertEquals(1, host.missedVoiceCallChannelRevision.value)
            assertEquals(1, host.appUpdatesChannelRevision.value)
            assertTrue(host.prefs.dndOverrideLostChannelIds().isEmpty())
            assertTrue(host.dndOverrideLostChannelIds.value.isEmpty())
        } finally {
            host.close()
        }
    }

    @Test
    fun backupImportCategoryResetAndRollbackUndoRecordLostDndOverridesAcrossStandardAndVipChannels() {
        val host = createHost("backup_reset_rollback_dnd_tracking")
        try {
            ensureAllVoiceAndUpdateChannels(host)

            // 1. Configure silent tones and export a settings backup.
            host.setNotificationTone(BackgroundNotificationChannel.VIP_FRIEND_IM, Prefs.NOTIFICATION_TONE_SILENT)
            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, Prefs.NOTIFICATION_TONE_SILENT)
            host.setIncomingVoiceCallRingtone(Prefs.NOTIFICATION_TONE_SILENT)
            host.setMissedVoiceCallTone(Prefs.NOTIFICATION_TONE_SILENT)
            host.setAppUpdatesTone(Prefs.NOTIFICATION_TONE_SILENT)
            runBlocking { host.awaitPendingToneRotations() }
            val backupJson = host.exportSettingsBackupJson(SettingsCategory.entries.toSet())
            val backupDoc = (SettingsBackupCodec.decode(backupJson) as SettingsBackupParseResult.Success).document

            // Switch back to default tones so importing the silent backup rotates all 5 categories.
            host.setNotificationTone(BackgroundNotificationChannel.VIP_FRIEND_IM, null)
            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, null)
            host.setIncomingVoiceCallRingtone(null)
            host.setMissedVoiceCallTone(null)
            host.setAppUpdatesTone(null)
            runBlocking { host.awaitPendingToneRotations() }
            host.dismissDndOverrideLostNotice()

            // Enable DND bypass on VIP_FRIEND_IM, standard + VIP incoming voice, VIP-only missed voice, and app updates.
            val vipRevBeforeImport = host.notificationChannelRevisions.value[BackgroundNotificationChannel.VIP_FRIEND_IM]!!
            val privateRevBeforeImport = host.notificationChannelRevisions.value[BackgroundNotificationChannel.PRIVATE_IM]!!
            val incomingRevBeforeImport = host.incomingVoiceCallChannelRevision.value
            val missedRevBeforeImport = host.missedVoiceCallChannelRevision.value
            val updatesRevBeforeImport = host.appUpdatesChannelRevision.value

            setChannelBypassDnd(BackgroundNotificationChannel.VIP_FRIEND_IM.versionedChannelId(vipRevBeforeImport), true)
            setChannelBypassDnd(BackgroundNotificationChannel.PRIVATE_IM.versionedChannelId(privateRevBeforeImport), false)
            setChannelBypassDnd(VoiceCallNotifications.incomingCallChannelId(incomingRevBeforeImport, isVipCaller = false), true)
            setChannelBypassDnd(VoiceCallNotifications.incomingCallChannelId(incomingRevBeforeImport, isVipCaller = true), true)
            setChannelBypassDnd(VoiceCallNotifications.missedCallChannelId(missedRevBeforeImport, isVipCaller = false), false)
            setChannelBypassDnd(VoiceCallNotifications.missedCallChannelId(missedRevBeforeImport, isVipCaller = true), true)
            setChannelBypassDnd(UpdateNotifications.channelId(updatesRevBeforeImport), true)

            val _ = host.importSettingsBackup(backupDoc, SettingsCategory.entries.toSet())
            runBlocking { host.awaitPendingToneRotations() }

            val expectedImportLost = setOf(
                BackgroundNotificationChannel.VIP_FRIEND_IM.channelId,
                Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID,
                Prefs.VIP_INCOMING_VOICE_CALL_TONE_CHANNEL_ID,
                Prefs.VIP_MISSED_VOICE_CALL_TONE_CHANNEL_ID,
                Prefs.APP_UPDATES_TONE_CHANNEL_ID,
            )
            assertEquals(expectedImportLost, host.prefs.dndOverrideLostChannelIds())
            assertEquals(expectedImportLost, host.dndOverrideLostChannelIds.value)

            // 2. Category reset: dismiss prior notice, re-enable DND bypass on active rotated channels, and reset.
            host.dismissDndOverrideLostNotice()
            val vipRevBeforeReset = host.notificationChannelRevisions.value[BackgroundNotificationChannel.VIP_FRIEND_IM]!!
            val incomingRevBeforeReset = host.incomingVoiceCallChannelRevision.value
            val missedRevBeforeReset = host.missedVoiceCallChannelRevision.value
            val updatesRevBeforeReset = host.appUpdatesChannelRevision.value

            setChannelBypassDnd(BackgroundNotificationChannel.VIP_FRIEND_IM.versionedChannelId(vipRevBeforeReset), true)
            setChannelBypassDnd(VoiceCallNotifications.incomingCallChannelId(incomingRevBeforeReset, isVipCaller = false), false)
            setChannelBypassDnd(VoiceCallNotifications.incomingCallChannelId(incomingRevBeforeReset, isVipCaller = true), true)
            setChannelBypassDnd(VoiceCallNotifications.missedCallChannelId(missedRevBeforeReset, isVipCaller = false), true)
            setChannelBypassDnd(VoiceCallNotifications.missedCallChannelId(missedRevBeforeReset, isVipCaller = true), false)
            setChannelBypassDnd(UpdateNotifications.channelId(updatesRevBeforeReset), true)

            val rollback = host.resetSettingsCategories(SettingsCategory.entries.toSet())
            runBlocking { host.awaitPendingToneRotations() }

            val expectedResetLost = setOf(
                BackgroundNotificationChannel.VIP_FRIEND_IM.channelId,
                Prefs.VIP_INCOMING_VOICE_CALL_TONE_CHANNEL_ID,
                Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID,
                Prefs.APP_UPDATES_TONE_CHANNEL_ID,
            )
            assertEquals(expectedResetLost, host.prefs.dndOverrideLostChannelIds())
            assertEquals(expectedResetLost, host.dndOverrideLostChannelIds.value)

            // 3. Rollback undo: dismiss prior notice, re-enable DND bypass on reset channels, and undo reset.
            host.dismissDndOverrideLostNotice()
            val vipRevBeforeUndo = host.notificationChannelRevisions.value[BackgroundNotificationChannel.VIP_FRIEND_IM]!!
            val incomingRevBeforeUndo = host.incomingVoiceCallChannelRevision.value
            val missedRevBeforeUndo = host.missedVoiceCallChannelRevision.value
            val updatesRevBeforeUndo = host.appUpdatesChannelRevision.value

            setChannelBypassDnd(BackgroundNotificationChannel.VIP_FRIEND_IM.versionedChannelId(vipRevBeforeUndo), true)
            setChannelBypassDnd(VoiceCallNotifications.incomingCallChannelId(incomingRevBeforeUndo, isVipCaller = false), true)
            setChannelBypassDnd(VoiceCallNotifications.incomingCallChannelId(incomingRevBeforeUndo, isVipCaller = true), true)
            setChannelBypassDnd(VoiceCallNotifications.missedCallChannelId(missedRevBeforeUndo, isVipCaller = false), true)
            setChannelBypassDnd(VoiceCallNotifications.missedCallChannelId(missedRevBeforeUndo, isVipCaller = true), true)
            setChannelBypassDnd(UpdateNotifications.channelId(updatesRevBeforeUndo), true)

            host.restoreSettingsRollback(rollback)
            runBlocking { host.awaitPendingToneRotations() }

            val expectedUndoLost = setOf(
                BackgroundNotificationChannel.VIP_FRIEND_IM.channelId,
                Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID,
                Prefs.VIP_INCOMING_VOICE_CALL_TONE_CHANNEL_ID,
                Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID,
                Prefs.VIP_MISSED_VOICE_CALL_TONE_CHANNEL_ID,
                Prefs.APP_UPDATES_TONE_CHANNEL_ID,
            )
            assertEquals(expectedUndoLost, host.prefs.dndOverrideLostChannelIds())
            assertEquals(expectedUndoLost, host.dndOverrideLostChannelIds.value)
        } finally {
            host.close()
        }
    }

    @Test
    fun recoveryBannerAppearsAfterInteractiveRotationAndClearsOnlyReEnabledChannels() {
        val host = createHost("interactive_banner_recovery_ui")
        try {
            ensureAllVoiceAndUpdateChannels(host)

            setChannelBypassDnd(BackgroundNotificationChannel.VIP_FRIEND_IM.versionedChannelId(1), true)
            setChannelBypassDnd(VoiceCallNotifications.incomingCallChannelId(2, isVipCaller = false), true)
            setChannelBypassDnd(VoiceCallNotifications.incomingCallChannelId(2, isVipCaller = true), true)

            host.setNotificationTone(BackgroundNotificationChannel.VIP_FRIEND_IM, Prefs.NOTIFICATION_TONE_SILENT)
            host.setIncomingVoiceCallRingtone(Prefs.NOTIFICATION_TONE_SILENT)
            runBlocking { host.awaitPendingToneRotations() }

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        NotificationAlertsAndTonesPanel(host = host)
                    }
                }
            }

            val _ = composeRule.onNodeWithTag("sound_notif_dnd_reenable_notice").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("sound_notif_dnd_reenable_${BackgroundNotificationChannel.VIP_FRIEND_IM.channelId}")
                .assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("sound_notif_dnd_reenable_${Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID}")
                .assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("sound_notif_dnd_reenable_${Prefs.VIP_INCOMING_VOICE_CALL_TONE_CHANNEL_ID}")
                .assertIsDisplayed()

            // Simulate user re-enabling DND bypass on the rotated VIP incoming voice channel only.
            val newIncomingRev = host.incomingVoiceCallChannelRevision.value
            setChannelBypassDnd(VoiceCallNotifications.incomingCallChannelId(newIncomingRev, isVipCaller = true), true)
            host.refreshDndOverrideLostChannels()
            composeRule.waitForIdle()

            val expectedRemaining = setOf(
                BackgroundNotificationChannel.VIP_FRIEND_IM.channelId,
                Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID,
            )
            assertEquals(expectedRemaining, host.dndOverrideLostChannelIds.value)
            assertEquals(expectedRemaining, host.prefs.dndOverrideLostChannelIds())
            composeRule.onNodeWithTag("sound_notif_dnd_reenable_${Prefs.VIP_INCOMING_VOICE_CALL_TONE_CHANNEL_ID}")
                .assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("sound_notif_dnd_reenable_${BackgroundNotificationChannel.VIP_FRIEND_IM.channelId}")
                .assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("sound_notif_dnd_reenable_${Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID}")
                .assertIsDisplayed()

            host.dismissDndOverrideLostNotice()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("sound_notif_dnd_reenable_notice").assertDoesNotExist()
            assertTrue(host.prefs.dndOverrideLostChannelIds().isEmpty())
        } finally {
            host.close()
        }
    }

    @Test
    fun radarAlertImportanceMigrationRecordsLostDndOverrideInPrefsAndViewerHost() {
        val sp = app.getSharedPreferences("radar_migration_dnd_${System.nanoTime()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp)
        prefs.notifyRadarImportanceMigrated = false
        prefs.setNotificationChannelRevision(BackgroundNotificationChannel.RADAR_ALERTS.channelId, 1)

        nm.createNotificationChannel(
            NotificationChannel(
                BackgroundNotificationChannel.RADAR_ALERTS.versionedChannelId(1),
                "Radar Alerts",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setBypassDnd(true)
            },
        )

        val host = ViewerHost(app = app, prefs = prefs, bugReporter = AutoBugReporter(app, prefs))
        try {
            runBlocking { host.backgroundNotifications.awaitInitialChannelRegistration() }

            assertTrue(prefs.notifyRadarImportanceMigrated)
            assertEquals(2, prefs.notificationChannelRevision(BackgroundNotificationChannel.RADAR_ALERTS.channelId))
            assertEquals(2, host.notificationChannelRevisions.value[BackgroundNotificationChannel.RADAR_ALERTS])
            assertNull(nm.getNotificationChannel(BackgroundNotificationChannel.RADAR_ALERTS.versionedChannelId(1)))
            val migrated = nm.getNotificationChannel(BackgroundNotificationChannel.RADAR_ALERTS.versionedChannelId(2))
            assertNotNull(migrated)
            assertEquals(NotificationManager.IMPORTANCE_DEFAULT, migrated!!.importance)
            assertEquals(setOf(BackgroundNotificationChannel.RADAR_ALERTS.channelId), prefs.dndOverrideLostChannelIds())
            assertEquals(setOf(BackgroundNotificationChannel.RADAR_ALERTS.channelId), host.dndOverrideLostChannelIds.value)
        } finally {
            host.close()
        }

        // Verify standalone poster default callback persists to Prefs(app) only when canBypassDnd() == true.
        val defaultPrefs = Prefs(app)
        defaultPrefs.setDndOverrideLostChannelIds(emptySet())
        defaultPrefs.setNotificationChannelRevision(BackgroundNotificationChannel.RADAR_ALERTS.channelId, 3)
        nm.createNotificationChannel(
            NotificationChannel(
                BackgroundNotificationChannel.RADAR_ALERTS.versionedChannelId(3),
                "Radar Alerts",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setBypassDnd(false)
            },
        )
        var migratedFlag = false
        val posterWithoutDnd = AndroidBackgroundNotificationPoster(
            context = app,
            channelConfigProvider = backgroundNotificationChannelConfigProvider(defaultPrefs),
            isRadarImportanceMigrated = { migratedFlag },
            markRadarImportanceMigrated = { migratedFlag = true },
        )
        posterWithoutDnd.ensureChannelsRegistered()
        assertTrue(migratedFlag)
        assertEquals(4, defaultPrefs.notificationChannelRevision(BackgroundNotificationChannel.RADAR_ALERTS.channelId))
        assertFalse(BackgroundNotificationChannel.RADAR_ALERTS.channelId in defaultPrefs.dndOverrideLostChannelIds())
    }

    @Test
    fun eventReminderEnsureChannelRotationRecordsLostDndOverrideInPrefsAndViewerHost() {
        val defaultPrefs = Prefs(app)
        val baseId = BackgroundNotificationChannel.EVENT_REMINDERS.channelId
        val defaultNotifUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            ?: Settings.System.DEFAULT_NOTIFICATION_URI
        val notifAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        // Ensure ViewerHost is initialized on app.hostOrNull before rotating.
        val host = app.host
        host.dismissDndOverrideLostNotice()
        runBlocking { host.backgroundNotifications.awaitInitialChannelRegistration() }

        defaultPrefs.setDndOverrideLostChannelIds(emptySet())
        defaultPrefs.setNotificationChannelRevision(baseId, 5)
        defaultPrefs.setNotificationToneUri(baseId, Prefs.NOTIFICATION_TONE_SILENT)
        host.syncNotificationChannelRevision(BackgroundNotificationChannel.EVENT_REMINDERS, 5)

        nm.createNotificationChannel(
            NotificationChannel(
                BackgroundNotificationChannel.EVENT_REMINDERS.versionedChannelId(5),
                "Event Reminders",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                setSound(defaultNotifUri, notifAttrs)
                setBypassDnd(true)
            },
        )

        val rotatedId = EventReminderNotification.ensureChannel(
            context = app,
            reconcileSoundMismatch = true,
        )

        assertEquals(BackgroundNotificationChannel.EVENT_REMINDERS.versionedChannelId(6), rotatedId)
        assertEquals(6, defaultPrefs.notificationChannelRevision(baseId))
        assertEquals(6, host.notificationChannelRevisions.value[BackgroundNotificationChannel.EVENT_REMINDERS])
        assertNull(nm.getNotificationChannel(BackgroundNotificationChannel.EVENT_REMINDERS.versionedChannelId(5)))
        val newChannel = nm.getNotificationChannel(rotatedId)
        assertNotNull(newChannel)
        assertNull(newChannel!!.sound)
        assertTrue(baseId in defaultPrefs.dndOverrideLostChannelIds())
        assertTrue(baseId in host.dndOverrideLostChannelIds.value)
    }
}
