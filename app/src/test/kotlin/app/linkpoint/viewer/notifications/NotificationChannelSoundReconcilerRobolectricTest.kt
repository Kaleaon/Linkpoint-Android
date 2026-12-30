package app.linkpoint.viewer.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.graphics.Color
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.viewer.AndroidBackgroundNotificationPoster
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.NotificationChannelSoundReconciler
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.backgroundNotificationChannelConfigProvider
import app.linkpoint.viewer.calendar.EventReminderNotification
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.appUpdatesChannelRevision
import app.linkpoint.viewer.data.appUpdatesToneUri
import app.linkpoint.viewer.data.dndOverrideLostChannelIds
import app.linkpoint.viewer.data.incomingVoiceCallChannelRevision
import app.linkpoint.viewer.data.incomingVoiceCallRingtoneUri
import app.linkpoint.viewer.data.missedVoiceCallChannelRevision
import app.linkpoint.viewer.data.missedVoiceCallToneUri
import app.linkpoint.viewer.data.notificationChannelRevision
import app.linkpoint.viewer.data.pendingNotificationChannelRestoreReconcile
import app.linkpoint.viewer.data.setNotificationChannelRevision
import app.linkpoint.viewer.data.setNotificationToneUri
import app.linkpoint.viewer.update.AndroidUpdateNotificationPoster
import app.linkpoint.viewer.update.ReleaseInfo
import app.linkpoint.viewer.update.UpdateNotifications
import app.linkpoint.viewer.voice.VoiceCallNotifications
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class NotificationChannelSoundReconcilerRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: TestLinkpointApp
    private lateinit var nm: NotificationManager

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        nm = app.getSystemService(NotificationManager::class.java)!!
        val _ = app.getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        for (channel in nm.notificationChannels.orEmpty()) {
            nm.deleteNotificationChannel(channel.id)
        }
        VoiceCallNotifications.clearTrackedNotificationsForTest()
        UpdateNotifications.activeRelease = null
    }

    private fun defaultNotificationUri(): Uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        ?: Settings.System.DEFAULT_NOTIFICATION_URI

    private fun defaultRingtoneUri(): Uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        ?: Settings.System.DEFAULT_RINGTONE_URI

    @Test
    fun reconcileAllRotatesAll12MismatchedChannelsPreservesCustomizationsAndIsIdempotent() {
        val prefs = Prefs(app)
        val defaultNotifUri = defaultNotificationUri()
        val defaultRingUri = defaultRingtoneUri()
        val notifAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val ringAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val customPattern = longArrayOf(0L, 120L, 80L, 240L)

        // Seed all 9 BackgroundNotificationChannel v1 channels with default sound + custom OS attributes,
        // while Prefs expects Silent on every category.
        for (channel in BackgroundNotificationChannel.entries) {
            val ch = NotificationChannel(
                channel.versionedChannelId(1),
                channel.displayName,
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                enableVibration(true)
                vibrationPattern = customPattern
                lightColor = Color.GREEN
                enableLights(true)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                setShowBadge(false)
                setBypassDnd(true)
                setAllowBubbles(false)
                setSound(defaultNotifUri, notifAttrs)
            }
            nm.createNotificationChannel(ch)
            prefs.setNotificationToneUri(channel.channelId, Prefs.NOTIFICATION_TONE_SILENT)
        }

        // Seed incoming voice call v2 (default ringtone -> Prefs expects silent)
        val incomingV2 = NotificationChannel(
            VoiceCallNotifications.incomingCallChannelId(VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION),
            "Incoming Voice Calls",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            enableVibration(true)
            vibrationPattern = customPattern
            lightColor = Color.BLUE
            enableLights(true)
            lockscreenVisibility = Notification.VISIBILITY_SECRET
            setShowBadge(false)
            setBypassDnd(true)
            setSound(defaultRingUri, ringAttrs)
        }
        nm.createNotificationChannel(incomingV2)
        prefs.incomingVoiceCallRingtoneUri = Prefs.NOTIFICATION_TONE_SILENT

        // Seed missed voice call v1 (default notif -> Prefs expects silent)
        val missedV1 = NotificationChannel(
            VoiceCallNotifications.missedCallChannelId(VoiceCallNotifications.DEFAULT_MISSED_CALL_CHANNEL_REVISION),
            "Missed Voice Calls",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            enableLights(true)
            lightColor = Color.CYAN
            setBypassDnd(true)
            setSound(defaultNotifUri, notifAttrs)
        }
        nm.createNotificationChannel(missedV1)
        prefs.missedVoiceCallToneUri = Prefs.NOTIFICATION_TONE_SILENT

        // Seed app updates v1 (default notif -> Prefs expects silent)
        val updatesV1 = NotificationChannel(
            UpdateNotifications.channelId(UpdateNotifications.DEFAULT_CHANNEL_REVISION),
            "App Updates",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            enableVibration(true)
            vibrationPattern = customPattern
            setBypassDnd(true)
            setShowBadge(false)
            setSound(defaultNotifUri, notifAttrs)
        }
        nm.createNotificationChannel(updatesV1)
        prefs.appUpdatesToneUri = Prefs.NOTIFICATION_TONE_SILENT

        // Run reconciliation across all 13 channels (10 BackgroundNotificationChannel + voice/update)
        val firstResult = NotificationChannelSoundReconciler.reconcileAll(
            context = app,
            prefs = prefs,
        )
        assertEquals(BackgroundNotificationChannel.entries.size + 3, firstResult.totalRotated)
        assertEquals(BackgroundNotificationChannel.entries.size, firstResult.rotatedBackgroundChannels.size)
        assertEquals(
            VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION + 1,
            firstResult.rotatedIncomingVoiceRevision,
        )
        assertEquals(
            VoiceCallNotifications.DEFAULT_MISSED_CALL_CHANNEL_REVISION + 1,
            firstResult.rotatedMissedVoiceRevision,
        )
        assertEquals(
            UpdateNotifications.DEFAULT_CHANNEL_REVISION + 1,
            firstResult.rotatedAppUpdatesRevision,
        )
        val expectedDndLostIds = buildSet {
            BackgroundNotificationChannel.entries.forEach { add(it.channelId) }
            add(Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID)
            add(Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID)
            add(Prefs.APP_UPDATES_TONE_CHANNEL_ID)
        }
        assertEquals(expectedDndLostIds, firstResult.dndOverrideLostChannelIds)
        assertEquals(expectedDndLostIds, prefs.dndOverrideLostChannelIds())

        // Verify all background channels rotated v1 -> v2, deleted v1, set silent sound, and kept OS customizations
        for (channel in BackgroundNotificationChannel.entries) {
            assertEquals(2, prefs.notificationChannelRevision(channel.channelId))
            assertNull(nm.getNotificationChannel(channel.versionedChannelId(1)))
            val rotated = nm.getNotificationChannel(channel.versionedChannelId(2))
            assertNotNull("Expected rotated channel for ${channel.channelId}", rotated)
            assertNull("Expected silent sound for ${channel.channelId}", rotated!!.sound)
            assertEquals(NotificationManager.IMPORTANCE_LOW, rotated.importance)
            assertTrue(rotated.shouldVibrate())
            assertArrayEquals(customPattern, rotated.vibrationPattern)
            assertEquals(Color.GREEN, rotated.lightColor)
            assertTrue(rotated.shouldShowLights())
            assertEquals(Notification.VISIBILITY_PRIVATE, rotated.lockscreenVisibility)
            assertFalse(rotated.canShowBadge())
            assertFalse(rotated.canBubble())
        }

        // Verify incoming voice call rotated v2 -> v3
        val expectedIncomingRev = VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION + 1
        assertEquals(expectedIncomingRev, prefs.incomingVoiceCallChannelRevision)
        assertNull(nm.getNotificationChannel(VoiceCallNotifications.incomingCallChannelId(2)))
        val rotatedIncoming = nm.getNotificationChannel(VoiceCallNotifications.incomingCallChannelId(expectedIncomingRev))
        assertNotNull(rotatedIncoming)
        assertNull(rotatedIncoming!!.sound)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, rotatedIncoming.importance)
        assertArrayEquals(customPattern, rotatedIncoming.vibrationPattern)
        assertEquals(Color.BLUE, rotatedIncoming.lightColor)

        // Verify missed voice call rotated v1 -> v2
        val expectedMissedRev = VoiceCallNotifications.DEFAULT_MISSED_CALL_CHANNEL_REVISION + 1
        assertEquals(expectedMissedRev, prefs.missedVoiceCallChannelRevision)
        assertNull(nm.getNotificationChannel(VoiceCallNotifications.missedCallChannelId(1)))
        val rotatedMissed = nm.getNotificationChannel(VoiceCallNotifications.missedCallChannelId(expectedMissedRev))
        assertNotNull(rotatedMissed)
        assertNull(rotatedMissed!!.sound)
        assertEquals(NotificationManager.IMPORTANCE_LOW, rotatedMissed.importance)
        assertEquals(Color.CYAN, rotatedMissed.lightColor)

        // Verify app updates rotated v1 -> v2
        val expectedUpdatesRev = UpdateNotifications.DEFAULT_CHANNEL_REVISION + 1
        assertEquals(expectedUpdatesRev, prefs.appUpdatesChannelRevision)
        assertNull(nm.getNotificationChannel(UpdateNotifications.channelId(1)))
        val rotatedUpdates = nm.getNotificationChannel(UpdateNotifications.channelId(expectedUpdatesRev))
        assertNotNull(rotatedUpdates)
        assertNull(rotatedUpdates!!.sound)
        assertEquals(NotificationManager.IMPORTANCE_LOW, rotatedUpdates.importance)
        assertArrayEquals(customPattern, rotatedUpdates.vibrationPattern)
        assertFalse(rotatedUpdates.canShowBadge())

        // Calling reconcileAll a second time performs zero rotations and zero revision increments
        val secondResult = NotificationChannelSoundReconciler.reconcileAll(
            context = app,
            prefs = prefs,
        )
        assertEquals(0, secondResult.totalRotated)
        assertTrue(secondResult.dndOverrideLostChannelIds.isEmpty())
        for (channel in BackgroundNotificationChannel.entries) {
            assertEquals(2, prefs.notificationChannelRevision(channel.channelId))
            assertNotNull(nm.getNotificationChannel(channel.versionedChannelId(2)))
            assertNull(nm.getNotificationChannel(channel.versionedChannelId(3)))
        }
        assertEquals(expectedIncomingRev, prefs.incomingVoiceCallChannelRevision)
        assertEquals(expectedMissedRev, prefs.missedVoiceCallChannelRevision)
        assertEquals(expectedUpdatesRev, prefs.appUpdatesChannelRevision)
    }

    @Test
    fun reconcileAllReportsOnlyRotatedChannelsThatPreviouslyHadDndOverrideEnabled() {
        val prefs = Prefs(app)
        val defaultNotifUri = defaultNotificationUri()
        val notifAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        // VIP_FRIEND_IM has DND override enabled and sound mismatch -> should be reported.
        nm.createNotificationChannel(
            NotificationChannel(
                BackgroundNotificationChannel.VIP_FRIEND_IM.versionedChannelId(1),
                "VIP Friend IMs",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                setBypassDnd(true)
                setSound(defaultNotifUri, notifAttrs)
            },
        )
        prefs.setNotificationToneUri(BackgroundNotificationChannel.VIP_FRIEND_IM.channelId, Prefs.NOTIFICATION_TONE_SILENT)

        // PRIVATE_IM has NO DND override and sound mismatch -> rotated, but NOT reported as DND-override lost.
        nm.createNotificationChannel(
            NotificationChannel(
                BackgroundNotificationChannel.PRIVATE_IM.versionedChannelId(1),
                "Private IMs",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                setSound(defaultNotifUri, notifAttrs)
            },
        )
        prefs.setNotificationToneUri(BackgroundNotificationChannel.PRIVATE_IM.channelId, Prefs.NOTIFICATION_TONE_SILENT)

        val result = NotificationChannelSoundReconciler.reconcileAll(context = app, prefs = prefs)
        assertEquals(2, result.totalRotated)
        assertEquals(setOf(BackgroundNotificationChannel.VIP_FRIEND_IM.channelId), result.dndOverrideLostChannelIds)
        assertEquals(setOf(BackgroundNotificationChannel.VIP_FRIEND_IM.channelId), prefs.dndOverrideLostChannelIds())
    }

    @Test
    fun ensureChannelsRegistrationPreservesOsSoundCustomizationsWithoutRotating() {
        val prefs = Prefs(app)
        val defaultNotifUri = defaultNotificationUri()
        val defaultRingUri = defaultRingtoneUri()
        val notifAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val ringAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        // 1. BackgroundNotificationManager / AndroidBackgroundNotificationPoster.ensureChannelsRegistered
        val customPrivateIm = NotificationChannel(
            BackgroundNotificationChannel.PRIVATE_IM.versionedChannelId(1),
            "Private IMs",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setSound(defaultNotifUri, notifAttrs)
            setBypassDnd(true)
            setShowBadge(false)
        }
        nm.createNotificationChannel(customPrivateIm)
        prefs.setNotificationToneUri(BackgroundNotificationChannel.PRIVATE_IM.channelId, Prefs.NOTIFICATION_TONE_SILENT)

        val updatedRevisions = LinkedHashMap<BackgroundNotificationChannel, Int>()
        val poster = AndroidBackgroundNotificationPoster(
            context = app,
            channelConfigProvider = backgroundNotificationChannelConfigProvider(prefs),
            onChannelRevisionUpdated = { ch, rev ->
                prefs.setNotificationChannelRevision(ch.channelId, rev)
                updatedRevisions[ch] = rev
            },
        )
        poster.ensureChannelsRegistered()

        assertTrue("Normal registration must not rotate OS-customized channels", updatedRevisions.isEmpty())
        assertEquals(1, prefs.notificationChannelRevision(BackgroundNotificationChannel.PRIVATE_IM.channelId))
        val privateImV1 = nm.getNotificationChannel("private_im_v1")
        assertNotNull(privateImV1)
        assertNull(nm.getNotificationChannel("private_im_v2"))
        assertEquals(defaultNotifUri, privateImV1!!.sound)
        assertEquals(NotificationManager.IMPORTANCE_LOW, privateImV1.importance)
        assertTrue(privateImV1.canBypassDnd())
        assertFalse(privateImV1.canShowBadge())

        // 2. VoiceCallNotifications.ensureChannels
        nm.createNotificationChannel(
            NotificationChannel(
                VoiceCallNotifications.incomingCallChannelId(2),
                "Incoming Voice Calls",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                setSound(defaultRingUri, ringAttrs)
                setBypassDnd(true)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(
                VoiceCallNotifications.missedCallChannelId(1),
                "Missed Voice Calls",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setSound(defaultNotifUri, notifAttrs)
                enableLights(true)
                lightColor = Color.MAGENTA
            },
        )
        prefs.incomingVoiceCallRingtoneUri = Prefs.NOTIFICATION_TONE_SILENT
        prefs.missedVoiceCallToneUri = Prefs.NOTIFICATION_TONE_SILENT

        VoiceCallNotifications.ensureChannels(
            context = app,
            nm = nm,
        )
        assertEquals(2, prefs.incomingVoiceCallChannelRevision)
        assertEquals(1, prefs.missedVoiceCallChannelRevision)
        val incomingV2 = nm.getNotificationChannel("voice_incoming_call_v2")
        val missedV1 = nm.getNotificationChannel("voice_missed_call_v1")
        assertNotNull(incomingV2)
        assertNotNull(missedV1)
        assertNull(nm.getNotificationChannel("voice_incoming_call_v3"))
        assertNull(nm.getNotificationChannel("voice_missed_call_v2"))
        assertEquals(defaultRingUri, incomingV2!!.sound)
        assertTrue(incomingV2.canBypassDnd())
        assertEquals(defaultNotifUri, missedV1!!.sound)
        assertEquals(Color.MAGENTA, missedV1.lightColor)

        // 3. UpdateNotifications.ensureChannel
        nm.createNotificationChannel(
            NotificationChannel(
                UpdateNotifications.channelId(1),
                "App Updates",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setSound(defaultNotifUri, notifAttrs)
                setBypassDnd(true)
            },
        )
        prefs.appUpdatesToneUri = Prefs.NOTIFICATION_TONE_SILENT

        var updatesCallbackRev: Int? = null
        UpdateNotifications.ensureChannel(
            context = app,
            onRevisionUpdated = { updatesCallbackRev = it },
        )
        assertNull(updatesCallbackRev)
        assertEquals(1, prefs.appUpdatesChannelRevision)
        val updatesV1 = nm.getNotificationChannel("app_updates_v1")
        assertNotNull(updatesV1)
        assertNull(nm.getNotificationChannel("app_updates_v2"))
        assertEquals(defaultNotifUri, updatesV1!!.sound)
        assertEquals(NotificationManager.IMPORTANCE_LOW, updatesV1.importance)
        assertTrue(updatesV1.canBypassDnd())

        // 4. EventReminderNotification.ensureChannel
        nm.createNotificationChannel(
            NotificationChannel(
                BackgroundNotificationChannel.EVENT_REMINDERS.versionedChannelId(1),
                "Event Reminders",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                setSound(defaultNotifUri, notifAttrs)
            },
        )
        prefs.setNotificationToneUri(BackgroundNotificationChannel.EVENT_REMINDERS.channelId, Prefs.NOTIFICATION_TONE_SILENT)
        val reminderChannelId = EventReminderNotification.ensureChannel(app)
        assertEquals("event_reminders_v1", reminderChannelId)
        assertEquals(1, prefs.notificationChannelRevision(BackgroundNotificationChannel.EVENT_REMINDERS.channelId))
        assertEquals(defaultNotifUri, nm.getNotificationChannel("event_reminders_v1")?.sound)
        assertNull(nm.getNotificationChannel("event_reminders_v2"))
    }

    @Test
    fun unplayableRestoredToneUriFallsBackToSystemDefaultAndNeverLoopsAcrossColdStarts() {
        val prefs = Prefs(app)
        val missingToneUri = "content://nonexistent.provider/missing_device_tone_42"
        val defaultNotifUri = defaultNotificationUri()
        val defaultRingUri = defaultRingtoneUri()

        // Seed existing silent channels so the unplayable URI (which resolves to system default) is a real mismatch
        nm.createNotificationChannel(
            NotificationChannel(
                BackgroundNotificationChannel.GROUP_CHAT.versionedChannelId(1),
                "Group Chat",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { setSound(null, null) },
        )
        nm.createNotificationChannel(
            NotificationChannel(
                VoiceCallNotifications.incomingCallChannelId(2),
                "Incoming Voice Calls",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { setSound(null, null) },
        )
        nm.createNotificationChannel(
            NotificationChannel(
                VoiceCallNotifications.missedCallChannelId(1),
                "Missed Voice Calls",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { setSound(null, null) },
        )
        nm.createNotificationChannel(
            NotificationChannel(
                UpdateNotifications.channelId(1),
                "App Updates",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { setSound(null, null) },
        )

        prefs.setNotificationToneUri(BackgroundNotificationChannel.GROUP_CHAT.channelId, missingToneUri)
        prefs.incomingVoiceCallRingtoneUri = missingToneUri
        prefs.missedVoiceCallToneUri = missingToneUri
        prefs.appUpdatesToneUri = missingToneUri

        // Explicit one-shot restore reconciliation rotates each mismatched channel once to the system default sound
        val firstReconcile = NotificationChannelSoundReconciler.reconcileAll(app, prefs)
        assertEquals(4, firstReconcile.totalRotated)

        assertEquals(2, prefs.notificationChannelRevision(BackgroundNotificationChannel.GROUP_CHAT.channelId))
        assertEquals(defaultNotifUri, nm.getNotificationChannel("group_chat_v2")?.sound)
        assertEquals(3, prefs.incomingVoiceCallChannelRevision)
        assertEquals(defaultRingUri, nm.getNotificationChannel("voice_incoming_call_v3")?.sound)
        assertEquals(2, prefs.missedVoiceCallChannelRevision)
        assertEquals(defaultNotifUri, nm.getNotificationChannel("voice_missed_call_v2")?.sound)
        assertEquals(2, prefs.appUpdatesChannelRevision)
        assertEquals(defaultNotifUri, nm.getNotificationChannel("app_updates_v2")?.sound)

        // Subsequent cold starts & reconciliations: zero additional rotations even though Prefs still stores the unplayable URI
        repeat(2) {
            AndroidBackgroundNotificationPoster(
                context = app,
                channelConfigProvider = backgroundNotificationChannelConfigProvider(prefs),
            ).ensureChannelsRegistered()
            VoiceCallNotifications.ensureChannels(app, nm)
            UpdateNotifications.ensureChannel(app)
            val reconcile = NotificationChannelSoundReconciler.reconcileAll(app, prefs)
            assertEquals(0, reconcile.totalRotated)
        }

        assertEquals(2, prefs.notificationChannelRevision(BackgroundNotificationChannel.GROUP_CHAT.channelId))
        assertEquals(3, prefs.incomingVoiceCallChannelRevision)
        assertEquals(2, prefs.missedVoiceCallChannelRevision)
        assertEquals(2, prefs.appUpdatesChannelRevision)
    }

    @Test
    fun coldStartNotificationPostersPreserveOsSoundCustomizationsAndTargetActiveChannelIds() {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val shadowNm = Shadows.shadowOf(nm)
        val prefs = Prefs(app)

        // Seed OS-customized silent channels while Prefs still expects system default sound
        nm.createNotificationChannel(
            NotificationChannel(
                VoiceCallNotifications.incomingCallChannelId(2),
                "Incoming Voice Calls",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { setSound(null, null) },
        )
        nm.createNotificationChannel(
            NotificationChannel(
                VoiceCallNotifications.missedCallChannelId(1),
                "Missed Voice Calls",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { setSound(null, null) },
        )
        nm.createNotificationChannel(
            NotificationChannel(
                UpdateNotifications.channelId(1),
                "App Updates",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { setSound(null, null) },
        )
        prefs.incomingVoiceCallRingtoneUri = null
        prefs.missedVoiceCallToneUri = null
        prefs.appUpdatesToneUri = null

        val call = IncomingVoiceCall(
            callId = "cold-call-1",
            sessionId = UUID.randomUUID(),
            callerId = UUID.randomUUID(),
            callerName = "Alice",
        )
        assertTrue(VoiceCallNotifications.showIncomingCall(app, call))
        val incomingNotif = shadowNm.getNotification(VoiceCallNotifications.NOTIFICATION_ID_INCOMING_CALL)
        assertNotNull(incomingNotif)
        assertEquals("voice_incoming_call_v2", incomingNotif.channelId)
        assertNull(nm.getNotificationChannel("voice_incoming_call_v2")?.sound)
        assertNull(nm.getNotificationChannel("voice_incoming_call_v3"))

        assertTrue(VoiceCallNotifications.showMissedCall(app, call))
        val missedNotif = shadowNm.getNotification(
            VoiceCallNotifications.missedCallNotificationId(call.sessionId.toString()),
        )
        assertNotNull(missedNotif)
        assertEquals("voice_missed_call_v1", missedNotif.channelId)
        assertNull(nm.getNotificationChannel("voice_missed_call_v1")?.sound)
        assertNull(nm.getNotificationChannel("voice_missed_call_v2"))

        val release = ReleaseInfo(
            tag = "v9.9.9",
            name = "Test release",
            run = 999,
            apk = null,
        )
        AndroidUpdateNotificationPoster(app).postReadyToInstall(release)
        val updateNotif = shadowNm.getNotification(UpdateNotifications.NOTIFICATION_ID)
        assertNotNull(updateNotif)
        assertEquals("app_updates_v1", updateNotif.channelId)
        assertNull(nm.getNotificationChannel("app_updates_v1")?.sound)
        assertNull(nm.getNotificationChannel("app_updates_v2"))
    }

    @Test
    fun reconcileAllRepairsVipOnlyVoiceSoundMismatchRecordsSeparateDndLossAndAutoClearsOnRefresh() {
        val prefs = Prefs(app)
        val defaultNotifUri = defaultNotificationUri()
        val defaultRingUri = defaultRingtoneUri()
        val notifAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val ringAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        // Standard voice channels already match Prefs (silent), while VIP voice channels have
        // mismatched default sounds and active DND overrides.
        nm.createNotificationChannel(
            NotificationChannel(
                VoiceCallNotifications.incomingCallChannelId(2, isVipCaller = false),
                "Incoming Voice Calls",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                setSound(null, null)
                setBypassDnd(true)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(
                VoiceCallNotifications.incomingCallChannelId(2, isVipCaller = true),
                "VIP Incoming Voice Calls",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                setSound(defaultRingUri, ringAttrs)
                setBypassDnd(true)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(
                VoiceCallNotifications.missedCallChannelId(1, isVipCaller = false),
                "Missed Voice Calls",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                setSound(null, null)
                setBypassDnd(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(
                VoiceCallNotifications.missedCallChannelId(1, isVipCaller = true),
                "VIP Missed Voice Calls",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                setSound(defaultNotifUri, notifAttrs)
                setBypassDnd(true)
            },
        )
        prefs.incomingVoiceCallRingtoneUri = Prefs.NOTIFICATION_TONE_SILENT
        prefs.missedVoiceCallToneUri = Prefs.NOTIFICATION_TONE_SILENT

        val result = NotificationChannelSoundReconciler.reconcileAll(context = app, prefs = prefs)
        assertEquals(2, result.totalRotated)
        assertEquals(3, result.rotatedIncomingVoiceRevision)
        assertEquals(2, result.rotatedMissedVoiceRevision)
        assertEquals(
            setOf(
                Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID,
                Prefs.VIP_INCOMING_VOICE_CALL_TONE_CHANNEL_ID,
                Prefs.VIP_MISSED_VOICE_CALL_TONE_CHANNEL_ID,
            ),
            result.dndOverrideLostChannelIds,
        )
        assertEquals(result.dndOverrideLostChannelIds, prefs.dndOverrideLostChannelIds())

        // Both VIP channels rotated and repaired to silent sound.
        val rotatedVipIncoming = nm.getNotificationChannel("voice_vip_incoming_call_v3")
        val rotatedVipMissed = nm.getNotificationChannel("voice_vip_missed_call_v2")
        assertNotNull(rotatedVipIncoming)
        assertNotNull(rotatedVipMissed)
        assertNull(rotatedVipIncoming!!.sound)
        assertNull(rotatedVipMissed!!.sound)

        // Second reconciliation is a no-op.
        val second = NotificationChannelSoundReconciler.reconcileAll(context = app, prefs = prefs)
        assertEquals(0, second.totalRotated)
        assertTrue(second.dndOverrideLostChannelIds.isEmpty())

        // Simulate user re-enabling DND override on VIP incoming and VIP missed voice channels,
        // while leaving standard incoming voice DND override off.
        val host = app.host
        host.syncIncomingVoiceCallChannelRevision(3)
        host.syncMissedVoiceCallChannelRevision(2)
        rotatedVipIncoming.setBypassDnd(true)
        nm.createNotificationChannel(rotatedVipIncoming)
        rotatedVipMissed.setBypassDnd(true)
        nm.createNotificationChannel(rotatedVipMissed)

        host.refreshDndOverrideLostChannels()
        assertEquals(
            setOf(Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID),
            host.dndOverrideLostChannelIds.value,
        )
        assertEquals(
            setOf(Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID),
            prefs.dndOverrideLostChannelIds(),
        )
    }

    @Test
    fun updateNotificationsEnsureChannelReconcilesSoundDriftWhenOptedInAndRecordsDndLoss() {
        val prefs = Prefs(app)
        val defaultNotifUri = defaultNotificationUri()
        val notifAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val customPattern = longArrayOf(0L, 130L, 70L, 260L)

        nm.createNotificationChannel(
            NotificationChannel(
                UpdateNotifications.channelId(1),
                "App Updates",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                enableVibration(true)
                vibrationPattern = customPattern
                lightColor = Color.YELLOW
                enableLights(true)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                setShowBadge(false)
                setBypassDnd(true)
                setSound(defaultNotifUri, notifAttrs)
            },
        )
        prefs.appUpdatesToneUri = Prefs.NOTIFICATION_TONE_SILENT

        var callbackRevision: Int? = null
        UpdateNotifications.ensureChannel(
            context = app,
            onRevisionUpdated = { callbackRevision = it },
            reconcileSoundMismatch = true,
        )

        assertEquals(2, callbackRevision)
        assertEquals(2, prefs.appUpdatesChannelRevision)
        assertEquals(2, app.host.appUpdatesChannelRevision.value)
        val v2 = nm.getNotificationChannel("app_updates_v2")
        assertNotNull(v2)
        assertNull(v2!!.sound)
        assertEquals(NotificationManager.IMPORTANCE_LOW, v2.importance)
        assertTrue(v2.shouldVibrate())
        assertArrayEquals(customPattern, v2.vibrationPattern)
        assertEquals(Color.YELLOW, v2.lightColor)
        assertTrue(v2.shouldShowLights())
        assertEquals(Notification.VISIBILITY_PRIVATE, v2.lockscreenVisibility)
        assertFalse(v2.canShowBadge())
        assertTrue(Prefs.APP_UPDATES_TONE_CHANNEL_ID in prefs.dndOverrideLostChannelIds())
        assertTrue(Prefs.APP_UPDATES_TONE_CHANNEL_ID in app.host.dndOverrideLostChannelIds.value)

        // Idempotent once channel sound matches expected tone.
        var secondCallbackRevision: Int? = null
        UpdateNotifications.ensureChannel(
            context = app,
            onRevisionUpdated = { secondCallbackRevision = it },
            reconcileSoundMismatch = true,
        )
        assertNull(secondCallbackRevision)
        assertEquals(2, prefs.appUpdatesChannelRevision)
        assertNull(nm.getNotificationChannel("app_updates_v3"))
    }

    @Test
    fun updateNotificationPostersReconcileSoundDriftWhenRestoreReconcilePending() {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val shadowNm = Shadows.shadowOf(nm)
        val prefs = Prefs(app)
        val defaultNotifUri = defaultNotificationUri()
        val notifAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        nm.createNotificationChannel(
            NotificationChannel(
                UpdateNotifications.channelId(1),
                "App Updates",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                setSound(defaultNotifUri, notifAttrs)
            },
        )
        prefs.appUpdatesToneUri = Prefs.NOTIFICATION_TONE_SILENT
        prefs.pendingNotificationChannelRestoreReconcile = true

        val release = ReleaseInfo(
            tag = "v9.9.10",
            name = "Restore reconcile release",
            run = 1000,
            apk = null,
        )
        AndroidUpdateNotificationPoster(app).postReadyToInstall(release)

        val posted = shadowNm.getNotification(UpdateNotifications.NOTIFICATION_ID)
        assertNotNull(posted)
        assertEquals("app_updates_v2", posted.channelId)
        assertEquals(2, prefs.appUpdatesChannelRevision)
        assertEquals(2, app.host.appUpdatesChannelRevision.value)
        assertNull(nm.getNotificationChannel("app_updates_v2")?.sound)

        // Refreshing an active notification while restore reconciliation is still pending also
        // reconciles drift and republishes onto the newly rotated channel.
        prefs.appUpdatesToneUri = null
        prefs.pendingNotificationChannelRestoreReconcile = true
        UpdateNotifications.refreshActiveNotification(app)

        val refreshed = shadowNm.getNotification(UpdateNotifications.NOTIFICATION_ID)
        assertNotNull(refreshed)
        assertEquals("app_updates_v3", refreshed.channelId)
        assertEquals(3, prefs.appUpdatesChannelRevision)
        assertEquals(3, app.host.appUpdatesChannelRevision.value)
        assertEquals(defaultNotifUri, nm.getNotificationChannel("app_updates_v3")?.sound)
    }
}
