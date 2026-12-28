package app.linkpoint.viewer.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.AndroidBackgroundNotificationPoster
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.BackgroundNotificationChannelConfig
import app.linkpoint.viewer.NotificationChannelSoundReconciler
import app.linkpoint.viewer.RetiredNotificationChannelCleanupQueue
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.backgroundNotificationChannelConfigProvider
import app.linkpoint.viewer.calendar.EventReminderNotification
import app.linkpoint.viewer.data.LinkpointBackupAgent
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SettingsBackupCodec
import app.linkpoint.viewer.data.SettingsBackupParseResult
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.appUpdatesChannelRevision
import app.linkpoint.viewer.data.appUpdatesToneUri
import app.linkpoint.viewer.data.exportSettingsBackup
import app.linkpoint.viewer.data.importSettingsBackup
import app.linkpoint.viewer.data.incomingVoiceCallChannelRevision
import app.linkpoint.viewer.data.incomingVoiceCallRingtoneUri
import app.linkpoint.viewer.data.missedVoiceCallChannelRevision
import app.linkpoint.viewer.data.missedVoiceCallToneUri
import app.linkpoint.viewer.data.notificationChannelRevision
import app.linkpoint.viewer.data.pendingNotificationChannelRestoreReconcile
import app.linkpoint.viewer.data.setNotificationChannelRevision
import app.linkpoint.viewer.data.setNotificationToneUri
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.KeywordAlertsSettingsPanel
import app.linkpoint.viewer.update.UpdateNotifications
import app.linkpoint.viewer.voice.VoiceCallNotifications
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class ExplicitChannelRotationAndDeferredCleanupRobolectricTest {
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
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val _ = app.getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        nm.cancelAll()
        for (channel in nm.notificationChannels.orEmpty()) {
            nm.deleteNotificationChannel(channel.id)
        }
        VoiceCallNotifications.clearTrackedNotificationsForTest()
        UpdateNotifications.activeRelease = null
    }

    @Test
    fun osChannelSoundEditsSurviveRestartLocaleRefreshAndEventReminderAlarmForAll12Channels() {
        val prefs = Prefs(app)
        val customOsSound = "content://media/internal/audio/media/777".toUri()
        val notifAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val ringAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        // Seed all 12 customizable OS channels with user-chosen OS custom sounds while Prefs stores default (null).
        for (channel in BackgroundNotificationChannel.entries) {
            nm.createNotificationChannel(
                NotificationChannel(
                    channel.versionedChannelId(1),
                    channel.displayName,
                    channel.importance,
                ).apply { setSound(customOsSound, notifAttrs) },
            )
            prefs.setNotificationToneUri(channel.channelId, null)
        }
        nm.createNotificationChannel(
            NotificationChannel(
                VoiceCallNotifications.incomingCallChannelId(2),
                "Incoming Voice Calls",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { setSound(customOsSound, ringAttrs) },
        )
        nm.createNotificationChannel(
            NotificationChannel(
                VoiceCallNotifications.missedCallChannelId(1),
                "Missed Voice Calls",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { setSound(customOsSound, notifAttrs) },
        )
        nm.createNotificationChannel(
            NotificationChannel(
                UpdateNotifications.channelId(1),
                "App Updates",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { setSound(customOsSound, notifAttrs) },
        )

        // 1. App restart via fresh ViewerHost (pendingNotificationChannelRestoreReconcile == false)
        val host = ViewerHost(app = app, prefs = prefs, bugReporter = AutoBugReporter(app, prefs))
        try {
            runBlocking { host.backgroundNotifications.awaitInitialChannelRegistration() }
            // 2. Locale refresh across all 12 channels
            var localeTag = "en-US"
            val poster = AndroidBackgroundNotificationPoster(
                context = app,
                channelConfigProvider = backgroundNotificationChannelConfigProvider(prefs),
                localeTagProvider = { localeTag },
            )
            poster.ensureChannelsRegistered()
            localeTag = "ja-JP"
            poster.ensureChannelsRegistered()
            VoiceCallNotifications.ensureChannels(app, nm)
            UpdateNotifications.ensureChannel(app)

            // 3. Event reminder alarm delivery
            val reminderChannelId = EventReminderNotification.ensureChannel(app)
            assertEquals("event_reminders_v1", reminderChannelId)

            // Assert all 12 channels kept their exact original IDs, revisions, and OS-customized sound
            for (channel in BackgroundNotificationChannel.entries) {
                assertEquals(1, prefs.notificationChannelRevision(channel.channelId))
                assertEquals(customOsSound, nm.getNotificationChannel(channel.versionedChannelId(1))?.sound)
                assertNull(nm.getNotificationChannel(channel.versionedChannelId(2)))
            }
            assertEquals(2, prefs.incomingVoiceCallChannelRevision)
            assertEquals(customOsSound, nm.getNotificationChannel("voice_incoming_call_v2")?.sound)
            assertNull(nm.getNotificationChannel("voice_incoming_call_v3"))

            assertEquals(1, prefs.missedVoiceCallChannelRevision)
            assertEquals(customOsSound, nm.getNotificationChannel("voice_missed_call_v1")?.sound)
            assertNull(nm.getNotificationChannel("voice_missed_call_v2"))

            assertEquals(1, prefs.appUpdatesChannelRevision)
            assertEquals(customOsSound, nm.getNotificationChannel("app_updates_v1")?.sound)
            assertNull(nm.getNotificationChannel("app_updates_v2"))
        } finally {
            host.close()
        }
    }

    @Test
    fun createBeforePublishOrderingEnforcedInViewerHostBackupControllerAndReconciler() {
        val rawSp = app.getSharedPreferences("create_before_publish_${System.nanoTime()}", Context.MODE_PRIVATE)
        val _ = rawSp.edit().clear().commit()
        val violations = CopyOnWriteArrayList<String>()
        val observedKeys = CopyOnWriteArrayList<String>()
        val interceptingSp = object : SharedPreferences by rawSp {
            override fun edit(): SharedPreferences.Editor {
                val delegate = rawSp.edit()
                return object : SharedPreferences.Editor by delegate {
                    override fun putInt(key: String?, value: Int): SharedPreferences.Editor {
                        if (key != null && key.startsWith(Prefs.KEY_NOTIFY_REVISION_PREFIX)) {
                            val _ = observedKeys.add(key)
                            val expectedChannelId = when (key) {
                                "${Prefs.KEY_NOTIFY_REVISION_PREFIX}${BackgroundNotificationChannel.PRIVATE_IM.channelId}" -> {
                                    BackgroundNotificationChannel.PRIVATE_IM.versionedChannelId(value)
                                }

                                "${Prefs.KEY_NOTIFY_REVISION_PREFIX}${Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID}" -> {
                                    VoiceCallNotifications.incomingCallChannelId(value)
                                }

                                "${Prefs.KEY_NOTIFY_REVISION_PREFIX}${Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID}" -> {
                                    VoiceCallNotifications.missedCallChannelId(value)
                                }

                                "${Prefs.KEY_NOTIFY_REVISION_PREFIX}${Prefs.APP_UPDATES_TONE_CHANNEL_ID}" -> {
                                    UpdateNotifications.channelId(value)
                                }

                                else -> null
                            }
                            if (expectedChannelId != null && nm.getNotificationChannel(expectedChannelId) == null) {
                                val _ = violations.add(
                                    "Prefs published $key -> $expectedChannelId before createNotificationChannel completed",
                                )
                            }
                        }
                        val _ = delegate.putInt(key, value)
                        return this
                    }
                }
            }
        }
        val prefs = Prefs(interceptingSp, DeviceTierDefaults.STANDARD)
        val host = ViewerHost(app = app, prefs = prefs, bugReporter = AutoBugReporter(app, prefs))
        try {
            runBlocking { host.backgroundNotifications.awaitInitialChannelRegistration() }
            VoiceCallNotifications.ensureChannels(app, nm)
            UpdateNotifications.ensureChannel(app)
            violations.clear()
            observedKeys.clear()

            // 1. ViewerHost explicit tone setters
            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, Prefs.NOTIFICATION_TONE_SILENT)
            host.setIncomingVoiceCallRingtone(Prefs.NOTIFICATION_TONE_SILENT)
            host.setMissedVoiceCallTone(Prefs.NOTIFICATION_TONE_SILENT)
            host.setAppUpdatesTone(Prefs.NOTIFICATION_TONE_SILENT)
            runBlocking { host.awaitPendingToneRotations() }

            assertTrue("Expected ViewerHost create-before-publish, got violations: $violations", violations.isEmpty())
            assertTrue(observedKeys.contains("${Prefs.KEY_NOTIFY_REVISION_PREFIX}${BackgroundNotificationChannel.PRIVATE_IM.channelId}"))
            assertTrue(observedKeys.contains("${Prefs.KEY_NOTIFY_REVISION_PREFIX}${Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID}"))
            assertTrue(observedKeys.contains("${Prefs.KEY_NOTIFY_REVISION_PREFIX}${Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID}"))
            assertTrue(observedKeys.contains("${Prefs.KEY_NOTIFY_REVISION_PREFIX}${Prefs.APP_UPDATES_TONE_CHANNEL_ID}"))
            assertEquals(2, host.notificationChannelRevisions.value[BackgroundNotificationChannel.PRIVATE_IM])
            assertEquals(3, host.incomingVoiceCallChannelRevision.value)
            assertEquals(2, host.missedVoiceCallChannelRevision.value)
            assertEquals(2, host.appUpdatesChannelRevision.value)

            // 2. ViewerHostSettingsBackupController manual backup import
            val exportedJson = host.exportSettingsBackupJson(SettingsCategory.entries.toSet())
            // Switch tones back to default so importing the silent backup rotates all 4 categories
            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, null)
            host.setIncomingVoiceCallRingtone(null)
            host.setMissedVoiceCallTone(null)
            host.setAppUpdatesTone(null)
            runBlocking { host.awaitPendingToneRotations() }
            violations.clear()
            observedKeys.clear()

            val decoded = (SettingsBackupCodec.decode(exportedJson) as SettingsBackupParseResult.Success).document
            val _ = host.importSettingsBackup(decoded, SettingsCategory.entries.toSet())
            runBlocking { host.awaitPendingToneRotations() }

            assertTrue("Expected BackupController create-before-publish, got violations: $violations", violations.isEmpty())
            assertTrue(observedKeys.contains("${Prefs.KEY_NOTIFY_REVISION_PREFIX}${BackgroundNotificationChannel.PRIVATE_IM.channelId}"))
            assertTrue(observedKeys.contains("${Prefs.KEY_NOTIFY_REVISION_PREFIX}${Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID}"))
            assertTrue(observedKeys.contains("${Prefs.KEY_NOTIFY_REVISION_PREFIX}${Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID}"))
            assertTrue(observedKeys.contains("${Prefs.KEY_NOTIFY_REVISION_PREFIX}${Prefs.APP_UPDATES_TONE_CHANNEL_ID}"))

            // 3. NotificationChannelSoundReconciler.reconcileAll
            violations.clear()
            observedKeys.clear()
            // Force mismatch between Prefs (default/null) and OS channels (currently silent)
            prefs.setNotificationToneUri(BackgroundNotificationChannel.PRIVATE_IM.channelId, null)
            prefs.incomingVoiceCallRingtoneUri = null
            prefs.missedVoiceCallToneUri = null
            prefs.appUpdatesToneUri = null

            val callbackViolations = CopyOnWriteArrayList<String>()
            val result = NotificationChannelSoundReconciler.reconcileAll(
                context = app,
                prefs = prefs,
                onBackgroundChannelRevisionUpdated = { ch, rev ->
                    if (nm.getNotificationChannel(ch.versionedChannelId(rev)) == null) {
                        val _ = callbackViolations.add("Callback published ${ch.versionedChannelId(rev)} before creation")
                    }
                },
                onIncomingVoiceRevisionUpdated = { rev ->
                    if (nm.getNotificationChannel(VoiceCallNotifications.incomingCallChannelId(rev)) == null) {
                        val _ = callbackViolations.add("Callback published incoming v$rev before creation")
                    }
                },
                onMissedVoiceRevisionUpdated = { rev ->
                    if (nm.getNotificationChannel(VoiceCallNotifications.missedCallChannelId(rev)) == null) {
                        val _ = callbackViolations.add("Callback published missed v$rev before creation")
                    }
                },
                onAppUpdatesRevisionUpdated = { rev ->
                    if (nm.getNotificationChannel(UpdateNotifications.channelId(rev)) == null) {
                        val _ = callbackViolations.add("Callback published updates v$rev before creation")
                    }
                },
            )
            assertTrue(result.totalRotated >= 4)
            assertTrue("Expected Reconciler Prefs create-before-publish, got: $violations", violations.isEmpty())
            assertTrue("Expected Reconciler callback create-before-publish, got: $callbackViolations", callbackViolations.isEmpty())
            assertTrue(observedKeys.contains("${Prefs.KEY_NOTIFY_REVISION_PREFIX}${BackgroundNotificationChannel.PRIVATE_IM.channelId}"))
            assertTrue(observedKeys.contains("${Prefs.KEY_NOTIFY_REVISION_PREFIX}${Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID}"))
            assertTrue(observedKeys.contains("${Prefs.KEY_NOTIFY_REVISION_PREFIX}${Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID}"))
            assertTrue(observedKeys.contains("${Prefs.KEY_NOTIFY_REVISION_PREFIX}${Prefs.APP_UPDATES_TONE_CHANNEL_ID}"))
        } finally {
            host.close()
        }
    }

    @Test
    fun deferredRetiredChannelCleanupKeepsActiveChannelUntilNotificationClearsAndHandlesOemErrors() {
        val prefs = Prefs(app)
        val poster = AndroidBackgroundNotificationPoster(
            context = app,
            channelConfigProvider = backgroundNotificationChannelConfigProvider(prefs),
        )
        poster.ensureChannelsRegistered()
        assertNotNull(nm.getNotificationChannel("private_im_v1"))

        // Post an active notification referencing private_im_v1
        val activeNotif = Notification.Builder(app, "private_im_v1")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Alice")
            .setContentText("Hello!")
            .build()
        nm.notify(2999, activeNotif)

        // Rotate private_im v1 -> v2 while active notification is still showing
        poster.rotateChannel(
            channel = BackgroundNotificationChannel.PRIVATE_IM,
            previousRevision = 1,
            newRevision = 2,
            toneUri = Prefs.NOTIFICATION_TONE_SILENT,
        )

        // v2 must exist AND v1 must remain registered and queued while the active notification references it
        assertNotNull(nm.getNotificationChannel("private_im_v2"))
        assertNotNull("Superseded channel must remain while active notification references it", nm.getNotificationChannel("private_im_v1"))
        assertTrue(RetiredNotificationChannelCleanupQueue.pendingChannelIds(app, prefs).contains("private_im_v1"))

        // Device-local retired queue and restore reconcile keys must never appear in exported settings backups
        prefs.pendingNotificationChannelRestoreReconcile = true
        val exported = SettingsBackupCodec.encode(
            prefs.exportSettingsBackup(appVersion = "1.0.0", categories = SettingsCategory.entries.toSet()),
        )
        assertFalse(exported.contains(Prefs.KEY_RETIRED_NOTIFICATION_CHANNELS))
        assertFalse(exported.contains(Prefs.KEY_PENDING_NOTIFY_CHANNEL_RESTORE_RECONCILE))
        prefs.pendingNotificationChannelRestoreReconcile = false

        // Restricted OEM ROM simulation: getActiveNotifications throwing must not throw or delete queued channels
        val deletedOnError = RetiredNotificationChannelCleanupQueue.drain(
            context = app,
            prefs = prefs,
            activeNotificationsProvider = { throw SecurityException("Restricted OEM ROM") },
        )
        assertTrue(deletedOnError.isEmpty())
        assertNotNull(nm.getNotificationChannel("private_im_v1"))
        assertTrue(RetiredNotificationChannelCleanupQueue.pendingChannelIds(app, prefs).contains("private_im_v1"))

        // Cancel the active notification and trigger cleanup -> private_im_v1 is now deleted
        nm.cancel(2999)
        val deletedAfterClear = RetiredNotificationChannelCleanupQueue.drain(context = app, prefs = prefs)
        assertEquals(setOf("private_im_v1"), deletedAfterClear)
        assertNull("Superseded channel must be deleted once active notifications clear", nm.getNotificationChannel("private_im_v1"))
        assertTrue(RetiredNotificationChannelCleanupQueue.pendingChannelIds(app, prefs).isEmpty())
        assertNotNull(nm.getNotificationChannel("private_im_v2"))
    }

    @Test
    fun eventReminderRawUriFastPathAndResolveSoundUriDefaultFallback() {
        // 1. AndroidBackgroundNotificationPoster.resolveSoundUri falls back to Settings.System.DEFAULT_NOTIFICATION_URI
        val fallbackUri = AndroidBackgroundNotificationPoster.resolveSoundUri(
            context = app,
            toneUri = null,
            defaultUriProvider = { null },
        )
        assertEquals(Settings.System.DEFAULT_NOTIFICATION_URI, fallbackUri)
        assertNull(
            AndroidBackgroundNotificationPoster.resolveSoundUri(
                context = app,
                toneUri = Prefs.NOTIFICATION_TONE_SILENT,
                defaultUriProvider = { null },
            ),
        )

        // 2. EventReminderNotification.ensureChannel uses raw URI equality fast-path without invoking resolveSound
        val prefs = Prefs(app)
        val customTone = "content://media/internal/audio/media/901"
        val customUri = customTone.toUri()
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        prefs.setNotificationChannelRevision(BackgroundNotificationChannel.EVENT_REMINDERS.channelId, 1)
        prefs.setNotificationToneUri(BackgroundNotificationChannel.EVENT_REMINDERS.channelId, customTone)
        nm.createNotificationChannel(
            NotificationChannel(
                BackgroundNotificationChannel.EVENT_REMINDERS.versionedChannelId(1),
                "Event Reminders",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { setSound(customUri, attrs) },
        )

        val resolveCalls = AtomicInteger(0)
        assertTrue(
            EventReminderNotification.currentChannelSoundMatches(
                context = app,
                revision = 1,
                expectedToneUri = customTone,
                resolveSound = {
                    val _ = resolveCalls.incrementAndGet()
                    fail("Raw URI fast-path must match without invoking resolveSound")
                    null
                },
            ),
        )
        val ensuredId = EventReminderNotification.ensureChannel(
            context = app,
            resolveSound = {
                val _ = resolveCalls.incrementAndGet()
                fail("Raw URI fast-path must match without invoking resolveSound")
                null
            },
            reconcileSoundMismatch = true,
        )
        assertEquals("event_reminders_v1", ensuredId)
        assertEquals(0, resolveCalls.get())
        assertEquals(1, prefs.notificationChannelRevision(BackgroundNotificationChannel.EVENT_REMINDERS.channelId))
    }

    @Test
    fun notificationsAndConnectionSettingsOpenChannelSettingsUsesPostRegistrationRevision() {
        val host = app.host
        host.setKeywordAlertsEnabled(true)
        host.syncNotificationChannelRevision(BackgroundNotificationChannel.KEYWORD_ALERTS, 1)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    KeywordAlertsSettingsPanel(
                        host = host,
                        presetGroup = PaletteFamily.entries.first(),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Advance host revision after initial composition (simulating revision update during/before registration)
        host.syncNotificationChannelRevision(BackgroundNotificationChannel.KEYWORD_ALERTS, 5)
        Shadows.shadowOf(app).clearNextStartedActivities()

        val _ = composeRule.onNodeWithTag("settings_keyword_alerts_os_settings")
            .performScrollTo()
            .performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(app).peekNextStartedActivity() != null
        }

        val launchedIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull(launchedIntent)
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, launchedIntent.action)
        assertEquals(
            BackgroundNotificationChannel.KEYWORD_ALERTS.versionedChannelId(5),
            launchedIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID),
        )
    }

    @Test
    fun autoBackupRestoreDeferredToViewerHostStartupRunsOnceAndPreservesLaterOsEdits() {
        val sp = app.getSharedPreferences("restore_fallback_${System.nanoTime()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val notifAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val defaultNotifUri = Settings.System.DEFAULT_NOTIFICATION_URI

        // Existing OS channel has default sound while restored Prefs expects Silent
        nm.createNotificationChannel(
            NotificationChannel(
                UpdateNotifications.channelId(1),
                "App Updates",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { setSound(defaultNotifUri, notifAttrs) },
        )
        prefs.appUpdatesToneUri = Prefs.NOTIFICATION_TONE_SILENT
        prefs.pendingNotificationChannelRestoreReconcile = true

        // First ViewerHost startup runs one-shot reconciliation and clears the flag
        val firstHost = ViewerHost(app = app, prefs = prefs, bugReporter = AutoBugReporter(app, prefs))
        try {
            runBlocking { firstHost.backgroundNotifications.awaitInitialChannelRegistration() }
            assertFalse(prefs.pendingNotificationChannelRestoreReconcile)
            assertEquals(2, prefs.appUpdatesChannelRevision)
            assertEquals(2, firstHost.appUpdatesChannelRevision.value)
            assertNull(nm.getNotificationChannel("app_updates_v2")?.sound)
        } finally {
            firstHost.close()
        }

        // User edits OS channel sound on v2 to custom sound
        val osCustomUri = "content://media/internal/audio/media/888".toUri()
        val v2 = nm.getNotificationChannel("app_updates_v2")!!
        v2.setSound(osCustomUri, notifAttrs)
        nm.createNotificationChannel(v2)

        // Second ViewerHost startup must NOT reconcile again and must preserve the OS custom sound
        val secondHost = ViewerHost(app = app, prefs = prefs, bugReporter = AutoBugReporter(app, prefs))
        try {
            runBlocking { secondHost.backgroundNotifications.awaitInitialChannelRegistration() }
            assertEquals(2, prefs.appUpdatesChannelRevision)
            assertEquals(2, secondHost.appUpdatesChannelRevision.value)
            assertEquals(osCustomUri, nm.getNotificationChannel("app_updates_v2")?.sound)
            assertNull(nm.getNotificationChannel("app_updates_v3"))
        } finally {
            secondHost.close()
        }
    }
}
