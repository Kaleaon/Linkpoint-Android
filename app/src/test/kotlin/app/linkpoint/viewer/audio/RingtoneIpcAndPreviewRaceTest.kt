package app.linkpoint.viewer.audio

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.DebugSettingResetResult
import app.linkpoint.viewer.data.DebugSettingRollback
import app.linkpoint.viewer.data.DebugSettingWriteResult
import app.linkpoint.viewer.data.PrefValueType
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SettingsBackupCodec
import app.linkpoint.viewer.data.SettingsBackupParseResult
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.TypedPrefValue
import app.linkpoint.viewer.data.appUpdatesChannelRevision
import app.linkpoint.viewer.data.appUpdatesToneUri
import app.linkpoint.viewer.data.importSettingsBackup
import app.linkpoint.viewer.data.incomingVoiceCallChannelRevision
import app.linkpoint.viewer.data.incomingVoiceCallRingtoneUri
import app.linkpoint.viewer.data.missedVoiceCallChannelRevision
import app.linkpoint.viewer.data.missedVoiceCallToneUri
import app.linkpoint.viewer.data.notificationToneUri
import app.linkpoint.viewer.data.resetSettingsCategories
import app.linkpoint.viewer.data.restoreSettingsRollback
import app.linkpoint.viewer.resetDebugSetting
import app.linkpoint.viewer.restoreDebugSettingRollback
import app.linkpoint.viewer.setNotifyLindenSales
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.KeywordAlertsSettingsPanel
import app.linkpoint.viewer.ui.KeywordAlertsUiTest
import app.linkpoint.viewer.ui.KeywordAlertsUiTest.ShadowPreviewRingtone
import app.linkpoint.viewer.ui.KeywordAlertsUiTest.ShadowPreviewRingtoneManager
import app.linkpoint.viewer.ui.NotificationAlertsAndTonesPanel
import app.linkpoint.viewer.ui.NotificationsSettingsPanel
import app.linkpoint.viewer.ui.SOUND_UI_SOUNDS_PANEL_KEY
import app.linkpoint.viewer.ui.SoundScreen
import app.linkpoint.viewer.ui.rememberResolvedNotificationToneTitle
import app.linkpoint.viewer.writeDebugSetting
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class RingtoneIpcAndPreviewRaceTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    @Test
    fun rememberResolvedNotificationToneTitleShowsFallbackImmediatelyAndResolvesOffMainThread() {
        val mainThreadName = Thread.currentThread().name
        val resolverEntered = CountDownLatch(1)
        val allowResolve = CountDownLatch(1)
        val resolverFinished = CountDownLatch(1)
        val resolverThreadName = AtomicReference<String?>(null)
        val executor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "tone-title-io-test")
        }
        val ioDispatcher = executor.asCoroutineDispatcher()
        var currentUri by mutableStateOf<String?>("content://media/internal/audio/media/901")

        try {
            composeRule.setContent {
                val ctx = LocalContext.current
                val label = rememberResolvedNotificationToneTitle(
                    context = ctx,
                    toneUri = currentUri,
                    defaultLabel = "System Default",
                    silentLabel = "Silent",
                    ioDispatcher = ioDispatcher,
                    titleResolver = { _, _, _, _ ->
                        resolverThreadName.set(Thread.currentThread().name)
                        resolverEntered.countDown()
                        try {
                            assertTrue(allowResolve.await(10, TimeUnit.SECONDS))
                            "Crystal Bell"
                        } finally {
                            resolverFinished.countDown()
                        }
                    },
                )
                Text(text = label, modifier = Modifier.testTag("resolved_tone_label"))
            }

            // Fallback label renders immediately before IO finishes.
            val _ = composeRule.onNodeWithTag("resolved_tone_label").assertTextEquals("System Default")
            assertTrue("Resolver should start on IO dispatcher", resolverEntered.await(10, TimeUnit.SECONDS))
            assertNotEquals(
                "Tone title resolution must not execute on the Main thread",
                mainThreadName,
                resolverThreadName.get(),
            )

            composeRule.mainClock.autoAdvance = false
            try {
                allowResolve.countDown()
                assertTrue("Resolver should complete on IO dispatcher", resolverFinished.await(10, TimeUnit.SECONDS))
                val _ = executor.submit {}.get(10, TimeUnit.SECONDS)
            } finally {
                composeRule.mainClock.autoAdvance = true
            }
            ShadowLooper.idleMainLooper()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("resolved_tone_label").assertTextEquals("Crystal Bell")

            // Switching to silent updates immediately without invoking resolver.
            currentUri = Prefs.NOTIFICATION_TONE_SILENT
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("resolved_tone_label").assertTextEquals("Silent")
        } finally {
            ioDispatcher.close()
            val _ = executor.shutdownNow()
        }
    }

    @Test
    @Config(shadows = [ShadowPreviewRingtoneManager::class, ShadowPreviewRingtone::class])
    fun soundScreenUiPreviewChipPreemptsActiveNotificationTonePreviewAndAllowsUiChime() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val audioManager = app.getSystemService(android.media.AudioManager::class.java)!!
        audioManager.ringerMode = android.media.AudioManager.RINGER_MODE_NORMAL
        val host = createHost("sound_screen_ui_preview_preempt_test")
        host.onActivityStarted()
        host.systemAudioPolicyGate.invalidateCachedState()
        host.systemAudioPolicyGate.warmUpAsync()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            host.systemAudioPolicyGate.allowsTonePreview()
        }
        val policyCoordinator = UiAudioPolicyCoordinator(
            policyGate = host.systemAudioPolicyGate,
            audioFocusCoordinator = host.audioFocusCoordinator,
            isAppInForeground = { host.appInForeground.value },
            isVoiceActive = { host.isVoiceOrRingingActive() },
        )

        // Hold tone preview focus to simulate an active notification tone preview.
        val focusOwner = Any()
        val granted = host.audioFocusCoordinator.requestTonePreviewFocus(focusOwner) {}
        assertEquals(android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED, granted)
        assertTrue(host.audioFocusCoordinator.isTonePreviewFocusActive)

        // While tone preview focus is active, passive UI interaction cues remain suppressed.
        assertFalse(policyCoordinator.canPlayInteraction(volume = 1f, userInitiated = false))

        // Release our synthetic focus owner and start a real notificationTonePreview via host.
        host.audioFocusCoordinator.abandonTonePreviewFocus(focusOwner)
        val previewStarted = host.previewNotificationTone(BackgroundNotificationChannel.PRIVATE_IM)
        assertTrue("Expected notification tone preview to start", previewStarted)
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            host.audioFocusCoordinator.isTonePreviewFocusActive
        }

        host.openSoundTargetKey.value = SOUND_UI_SOUNDS_PANEL_KEY
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                SoundScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Tapping an enabled UI preview chip stops notificationTonePreview so tone preview focus is released.
        val _ = composeRule.onNodeWithTag("sound_mixer_list")
            .performScrollToNode(hasTestTag("sound_test_payment"))
        val _ = composeRule.onNodeWithTag("sound_test_payment").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertFalse(
            "Tapping a UI preview chip must stop active notificationTonePreview",
            host.notificationTonePreview.isPreviewing.value,
        )
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            !host.audioFocusCoordinator.isTonePreviewFocusActive
        }
        assertFalse(
            "Tapping a UI preview chip must release tone preview focus so UI chime can play",
            host.audioFocusCoordinator.isTonePreviewFocusActive,
        )
        assertTrue(
            "UiAudioPolicyCoordinator should allow UI chime after preview chip preempts tone preview",
            policyCoordinator.canPlay(UiSoundEffect.MONEY_INCREASE, volume = 1f, userInitiated = true),
        )
        host.scope.cancel()
    }

    private fun persistReadGrant(app: Application, uri: Uri) {
        app.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION,
        )
    }

    private fun hasPersistedReadGrant(app: Application, uri: Uri): Boolean = app.contentResolver.persistedUriPermissions.any { perm ->
        perm.uri == uri && perm.isReadPermission
    }

    @Test
    fun viewerHostToneSettersUpdateUiImmediatelyAndSerializeChannelRotationsInOrder() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val host = createHost("viewer_host_async_tone_rotation_test")
        host.backgroundNotifications.ensureChannelsRegistered()

        val executor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "tone-rotation-io-test")
        }
        val ioDispatcher = executor.asCoroutineDispatcher()
        host.toneRotationDispatcher = ioDispatcher

        try {
            val toneA = "content://app.linkpoint.test.saf/rapid/tone_a.ogg"
            val toneB = "content://app.linkpoint.test.saf/rapid/tone_b.ogg"
            val toneC = "content://app.linkpoint.test.saf/rapid/tone_c.ogg"
            listOf(toneA, toneB, toneC).forEach { persistReadGrant(app, it.toUri()) }

            // Gate the worker thread so all 3 rapid calls enqueue before draining.
            val imGate = CountDownLatch(1)
            val _ = executor.submit { val _ = imGate.await(10, TimeUnit.SECONDS) }

            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, toneA)
            assertEquals(toneA, host.notificationToneUris.value[BackgroundNotificationChannel.PRIVATE_IM])
            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, toneB)
            assertEquals(toneB, host.notificationToneUris.value[BackgroundNotificationChannel.PRIVATE_IM])
            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, toneC)
            assertEquals(toneC, host.notificationToneUris.value[BackgroundNotificationChannel.PRIVATE_IM])

            imGate.countDown()
            runBlocking { host.awaitPendingToneRotations() }

            // 3 rapid tones coalesce into 1 final OS rotation (v1 -> v2) and release intermediate grants.
            assertEquals(2, host.notificationChannelRevisions.value[BackgroundNotificationChannel.PRIVATE_IM])
            assertEquals(toneC, host.notificationToneUris.value[BackgroundNotificationChannel.PRIVATE_IM])
            assertEquals(toneC, host.prefs.notificationToneUri(BackgroundNotificationChannel.PRIVATE_IM.channelId))
            assertNull(nm.getNotificationChannel("private_im_v1"))
            assertNotNull(nm.getNotificationChannel("private_im_v2"))
            assertFalse("Superseded intermediate tone A grant must be released", hasPersistedReadGrant(app, toneA.toUri()))
            assertFalse("Superseded intermediate tone B grant must be released", hasPersistedReadGrant(app, toneB.toUri()))
            assertTrue("Final tone C grant must remain persisted", hasPersistedReadGrant(app, toneC.toUri()))

            // Rapid incoming voice call ringtone changes also coalesce into 1 final OS rotation.
            val ring1 = "content://app.linkpoint.test.saf/rapid/ring_1.ogg"
            val ring2 = "content://app.linkpoint.test.saf/rapid/ring_2.ogg"
            listOf(ring1, ring2).forEach { persistReadGrant(app, it.toUri()) }

            val ringGate = CountDownLatch(1)
            val _ = executor.submit { val _ = ringGate.await(10, TimeUnit.SECONDS) }

            host.setIncomingVoiceCallRingtone(ring1)
            assertEquals(ring1, host.incomingVoiceCallRingtoneUri.value)
            host.setIncomingVoiceCallRingtone(ring2)
            assertEquals(ring2, host.incomingVoiceCallRingtoneUri.value)

            ringGate.countDown()
            runBlocking { host.awaitPendingToneRotations() }

            assertEquals(3, host.incomingVoiceCallChannelRevision.value)
            assertEquals(ring2, host.incomingVoiceCallRingtoneUri.value)
            assertEquals(ring2, host.prefs.incomingVoiceCallRingtoneUri)
            assertNull(nm.getNotificationChannel("voice_incoming_call_v2"))
            assertNotNull(nm.getNotificationChannel("voice_incoming_call_v3"))
            assertFalse("Superseded intermediate ringtone grant must be released", hasPersistedReadGrant(app, ring1.toUri()))
            assertTrue("Final ringtone grant must remain persisted", hasPersistedReadGrant(app, ring2.toUri()))
        } finally {
            host.scope.cancel()
            ioDispatcher.close()
            val _ = executor.shutdownNow()
        }
    }

    @Test
    fun cancelingViewerHostScopeStopsIncomingCallRingtoneAndReleasesAudioFocus() {
        val host = createHost("viewer_host_scope_teardown_test")
        val _ = host.audioFocusCoordinator.setMediaPlaybackWanted(true)
        assertTrue(host.audioFocusCoordinator.isMediaFocusHeld)

        val ringtoneOwner = Any()
        val ringtoneGranted = host.audioFocusCoordinator.requestRingtoneFocus(ringtoneOwner) {}
        assertEquals(android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED, ringtoneGranted)
        assertTrue(host.audioFocusCoordinator.isRingtoneFocusActive)

        // Start incoming call ringtone via host controller.
        host.incomingCallRingtone.start("call-teardown-1")

        // Canceling ViewerHost.scope must stop incomingCallRingtone and release all focus in audioFocusCoordinator.
        val scopeJob = host.scope.coroutineContext[kotlinx.coroutines.Job]
        assertNotNull(scopeJob)
        val completionCallbacksFinished = java.util.concurrent.atomic.AtomicBoolean(false)
        val _ = scopeJob!!.invokeOnCompletion { completionCallbacksFinished.set(true) }
        host.scope.cancel()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            completionCallbacksFinished.get()
        }
        assertTrue("Expected ViewerHost.scope completion callbacks to finish after cancel()", completionCallbacksFinished.get())

        assertFalse(host.incomingCallRingtone.isRinging.value)
        assertFalse(host.audioFocusCoordinator.isRingtoneFocusActive)
        assertFalse(host.audioFocusCoordinator.isTonePreviewFocusActive)
        assertFalse(host.audioFocusCoordinator.isMediaFocusHeld)
        assertFalse(host.audioFocusCoordinator.isVoiceFocusActive)
    }

    @Test
    fun backupRestoreResetAndRollbackSerializeToneRotationsWithConcurrentInteractiveEdits() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val host = createHost("backup_serialized_tone_rotation_test")
        host.backgroundNotifications.ensureChannelsRegistered()

        val executor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "backup-tone-rotation-io-test")
        }
        val ioDispatcher = executor.asCoroutineDispatcher()
        host.toneRotationDispatcher = ioDispatcher

        try {
            val backupImTone = "content://media/internal/audio/media/701"
            val backupRingTone = "content://media/internal/audio/media/702"
            val backupMissedTone = "content://media/internal/audio/media/703"
            val backupUpdatesTone = "content://media/internal/audio/media/704"

            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, backupImTone)
            host.setIncomingVoiceCallRingtone(backupRingTone)
            host.setMissedVoiceCallTone(backupMissedTone)
            host.setAppUpdatesTone(backupUpdatesTone)
            runBlocking { host.awaitPendingToneRotations() }

            val exportedJson = host.exportSettingsBackupJson(setOf(SettingsCategory.SOCIAL_AO))
            val backupDoc = (SettingsBackupCodec.decode(exportedJson) as SettingsBackupParseResult.Success).document

            // Reset SOCIAL_AO: optimistic UI flows clear immediately while IO rotations serialize off Main.
            val rollback = host.resetSettingsCategories(setOf(SettingsCategory.SOCIAL_AO))
            assertNull(host.notificationToneUris.value[BackgroundNotificationChannel.PRIVATE_IM])
            assertNull(host.incomingVoiceCallRingtoneUri.value)
            assertNull(host.missedVoiceCallToneUri.value)
            assertNull(host.appUpdatesToneUri.value)
            runBlocking { host.awaitPendingToneRotations() }

            assertEquals(3, host.notificationChannelRevisions.value[BackgroundNotificationChannel.PRIVATE_IM])
            assertEquals(4, host.incomingVoiceCallChannelRevision.value)
            assertEquals(3, host.missedVoiceCallChannelRevision.value)
            assertEquals(3, host.appUpdatesChannelRevision.value)

            // Interleave an interactive edit immediately followed by backup restore without awaiting in between.
            val interactiveImTone = "content://app.linkpoint.test.saf/backup_race/interactive_im.ogg"
            val interactiveRingTone = "content://app.linkpoint.test.saf/backup_race/interactive_ring.ogg"
            listOf(interactiveImTone, interactiveRingTone).forEach { persistReadGrant(app, it.toUri()) }

            val restoreGate = CountDownLatch(1)
            val _ = executor.submit { val _ = restoreGate.await(10, TimeUnit.SECONDS) }

            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, interactiveImTone)
            host.setIncomingVoiceCallRingtone(interactiveRingTone)
            val _ = host.importSettingsBackup(backupDoc, setOf(SettingsCategory.SOCIAL_AO))

            // Optimistic UI immediately reflects the latest backup restore values.
            assertEquals(backupImTone, host.notificationToneUris.value[BackgroundNotificationChannel.PRIVATE_IM])
            assertEquals(backupRingTone, host.incomingVoiceCallRingtoneUri.value)
            assertEquals(backupMissedTone, host.missedVoiceCallToneUri.value)
            assertEquals(backupUpdatesTone, host.appUpdatesToneUri.value)

            restoreGate.countDown()
            runBlocking { host.awaitPendingToneRotations() }

            // Latest-wins coalescing skips the superseded interactive rotations:
            // PRIVATE_IM: rev 3 -> rev 4 (backup restore only)
            // INCOMING_VOICE_CALL: rev 4 -> rev 5 (backup restore only)
            // MISSED_VOICE_CALL: rev 3 -> rev 4 (backup restore)
            // APP_UPDATES: rev 3 -> rev 4 (backup restore)
            assertEquals(4, host.notificationChannelRevisions.value[BackgroundNotificationChannel.PRIVATE_IM])
            assertEquals(backupImTone, host.notificationToneUris.value[BackgroundNotificationChannel.PRIVATE_IM])
            assertEquals(backupImTone, host.prefs.notificationToneUri(BackgroundNotificationChannel.PRIVATE_IM.channelId))
            assertNull(nm.getNotificationChannel("private_im_v3"))
            assertNotNull(nm.getNotificationChannel("private_im_v4"))
            assertFalse("Superseded interactive IM grant must be released", hasPersistedReadGrant(app, interactiveImTone.toUri()))

            assertEquals(5, host.incomingVoiceCallChannelRevision.value)
            assertEquals(backupRingTone, host.incomingVoiceCallRingtoneUri.value)
            assertEquals(backupRingTone, host.prefs.incomingVoiceCallRingtoneUri)
            assertNull(nm.getNotificationChannel("voice_incoming_call_v4"))
            assertNotNull(nm.getNotificationChannel("voice_incoming_call_v5"))
            assertFalse("Superseded interactive ringtone grant must be released", hasPersistedReadGrant(app, interactiveRingTone.toUri()))

            assertEquals(4, host.missedVoiceCallChannelRevision.value)
            assertEquals(backupMissedTone, host.missedVoiceCallToneUri.value)
            assertNull(nm.getNotificationChannel("voice_missed_call_v3"))
            assertNotNull(nm.getNotificationChannel("voice_missed_call_v4"))

            assertEquals(4, host.appUpdatesChannelRevision.value)
            assertEquals(backupUpdatesTone, host.appUpdatesToneUri.value)
            assertNull(nm.getNotificationChannel("app_updates_v3"))
            assertNotNull(nm.getNotificationChannel("app_updates_v4"))

            // Rollback of the earlier reset restores the pre-reset backup tones (already active -> no extra rotation).
            host.restoreSettingsRollback(rollback)
            runBlocking { host.awaitPendingToneRotations() }
            assertEquals(4, host.notificationChannelRevisions.value[BackgroundNotificationChannel.PRIVATE_IM])
            assertEquals(5, host.incomingVoiceCallChannelRevision.value)
        } finally {
            host.scope.cancel()
            ioDispatcher.close()
            val _ = executor.shutdownNow()
        }
    }

    @Test
    fun tonePickersUseNonBlockingSystemDefaultUriConstants() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("tone_picker_default_uri_constants_test")
        host.setKeywordAlertsEnabled(true)

        composeRule.setContent {
            val palette = Palettes.byKey("ink")
            LinkpointTheme(palette = palette) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NotificationAlertsAndTonesPanel(host = host)
                    KeywordAlertsSettingsPanel(host = host, presetGroup = PaletteFamily.entries.first())
                }
            }
        }

        // Standard notification channel picker uses Settings.System.DEFAULT_NOTIFICATION_URI.
        val _ = composeRule.onNodeWithTag("sound_notif_private_im_choose_tone").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(app).peekNextStartedActivity() != null
        }
        val imIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull(imIntent)
        assertEquals(
            Settings.System.DEFAULT_NOTIFICATION_URI,
            IntentCompat.getParcelableExtra(imIntent, RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, Uri::class.java),
        )

        // Incoming voice call picker uses Settings.System.DEFAULT_RINGTONE_URI.
        val _ = composeRule.onNodeWithTag("sound_notif_voice_incoming_call_choose_tone").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(app).peekNextStartedActivity() != null
        }
        val ringIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull(ringIntent)
        assertEquals(
            Settings.System.DEFAULT_RINGTONE_URI,
            IntentCompat.getParcelableExtra(ringIntent, RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, Uri::class.java),
        )

        // Keyword alerts picker in Settings uses Settings.System.DEFAULT_NOTIFICATION_URI.
        val _ = composeRule.onNodeWithTag("settings_keyword_alerts_choose_tone").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(app).peekNextStartedActivity() != null
        }
        val keywordIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull(keywordIntent)
        assertEquals(
            Settings.System.DEFAULT_NOTIFICATION_URI,
            IntentCompat.getParcelableExtra(keywordIntent, RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, Uri::class.java),
        )
        host.scope.cancel()
    }

    @Test
    fun notificationsSettingsPanelCountsAllFourteenCategoriesAndTracksVoiceAndUpdateToggles() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val host = createHost("notifications_panel_twelve_channels_test")

        // Enable all 15 notification categories explicitly.
        host.setNotifyPrivateIm(true)
        host.setNotifyVipFriendIm(true)
        host.setNotifyGroupChat(true)
        host.setNotifyLocalChat(true)
        host.setNotifyInventoryOffers(true)
        host.setNotifyLindenSales(true)
        host.setNotifyWorldAlerts(true)
        host.setNotifyRadarAlerts(true)
        host.setKeywordAlertsEnabled(true)
        host.setNotifyMcpApprovals(true)
        host.setNotifyEventReminders(true)
        host.setNotifyScheduledGroupNotices(true)
        host.setNotifyIncomingVoiceCalls(true)
        host.setNotifyMissedVoiceCalls(true)
        host.setNotifyAppUpdates(true)

        composeRule.setContent {
            val palette = Palettes.byKey("ink")
            LinkpointTheme(palette = palette) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NotificationsSettingsPanel(host = host, presetGroup = PaletteFamily.entries.first())
                }
            }
        }

        val _ = composeRule.onNodeWithTag("settings_notifications_panel").assertExists()
        val _ = composeRule.onNodeWithText("15 of 15 channels active", substring = true).assertExists()

        composeRule.runOnUiThread { host.setNotifyIncomingVoiceCalls(false) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("14 of 15 channels active", substring = true).assertExists()

        composeRule.runOnUiThread { host.setNotifyMissedVoiceCalls(false) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("13 of 15 channels active", substring = true).assertExists()

        composeRule.runOnUiThread { host.setNotifyAppUpdates(false) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("12 of 15 channels active", substring = true).assertExists()

        composeRule.runOnUiThread { host.setNotifyAppUpdates(true) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("13 of 15 channels active", substring = true).assertExists()
        host.scope.cancel()
    }

    @Test
    fun backgroundingUiAudioSurfacePreservesWarmPolicyCacheWhenBackgroundObserversActiveAndInvalidatesWhenIdle() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val audioManager = app.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        audioManager.ringerMode = android.media.AudioManager.RINGER_MODE_NORMAL
        val host = createHost("viewer_host_observer_owned_policy_cache_test")
        try {
            host.onActivityStarted()
            host.systemAudioPolicyGate.warmUpAsync()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.systemAudioPolicyGate.policyState.value.isCacheWarm
            }
            assertTrue(host.systemAudioPolicyGate.isObserving)

            // 1. Backgrounding UI while spoken readout is enabled keeps observers registered and cache warm.
            host.setSpokenReadoutEnabled(true)
            host.onActivityStopped()
            ShadowLooper.idleMainLooper()
            assertTrue(
                "Policy observers must remain registered while spoken readout is active",
                host.systemAudioPolicyGate.isObserving,
            )
            assertTrue(
                "Policy cache must remain warm when UI backgrounds with spoken readout active",
                host.systemAudioPolicyGate.policyState.value.isCacheWarm,
            )

            // 2. Backgrounding UI while DND presence sync is enabled keeps observers registered and cache warm.
            host.onActivityStarted()
            host.setSpokenReadoutEnabled(false)
            host.setSyncAndroidDndToBusy(true)
            host.onActivityStopped()
            ShadowLooper.idleMainLooper()
            assertTrue(host.systemAudioPolicyGate.isObserving)
            assertTrue(host.systemAudioPolicyGate.policyState.value.isCacheWarm)

            // 3. Backgrounding UI with no active background observers unregisters observers and resets cache to cold.
            host.onActivityStarted()
            host.setSyncAndroidDndToBusy(false)
            host.systemAudioPolicyGate.warmUpAsync()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.systemAudioPolicyGate.policyState.value.isCacheWarm
            }
            host.onActivityStopped()
            ShadowLooper.idleMainLooper()
            assertFalse(
                "Policy observers must unregister when UI backgrounds with no active background observers",
                host.systemAudioPolicyGate.isObserving,
            )
            assertFalse(
                "Policy cache must reset to cold when all policy observers stop",
                host.systemAudioPolicyGate.policyState.value.isCacheWarm,
            )
        } finally {
            host.close()
        }
    }

    @Test
    fun rapidToneRevertToActiveTonePreservesDndOverrideWithZeroRotations() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val host = createHost("rapid_tone_revert_dnd_preserved_test")
        host.backgroundNotifications.ensureChannelsRegistered()

        val executor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "tone-revert-dnd-io-test")
        }
        val ioDispatcher = executor.asCoroutineDispatcher()
        host.toneRotationDispatcher = ioDispatcher

        try {
            val toneA = "content://app.linkpoint.test.saf/dnd_revert/tone_a.ogg"
            val toneB = "content://app.linkpoint.test.saf/dnd_revert/tone_b.ogg"
            listOf(toneA, toneB).forEach { persistReadGrant(app, it.toUri()) }

            // Establish toneA as the active channel sound and enable Override Do Not Disturb.
            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, toneA)
            runBlocking { host.awaitPendingToneRotations() }
            val initialRev = host.notificationChannelRevisions.value[BackgroundNotificationChannel.PRIVATE_IM]!!
            assertEquals(2, initialRev)
            val initialChannelId = BackgroundNotificationChannel.PRIVATE_IM.versionedChannelId(initialRev)
            val activeChannel = nm.getNotificationChannel(initialChannelId)!!
            activeChannel.setBypassDnd(true)
            assertTrue("Precondition: active channel must bypass DND", nm.getNotificationChannel(initialChannelId)!!.canBypassDnd())

            // Gate worker so A -> B -> A enqueues back-to-back before draining.
            val gate = CountDownLatch(1)
            val _ = executor.submit { val _ = gate.await(10, TimeUnit.SECONDS) }

            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, toneA)
            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, toneB)
            assertEquals(toneB, host.notificationToneUris.value[BackgroundNotificationChannel.PRIVATE_IM])
            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, toneA)
            assertEquals(toneA, host.notificationToneUris.value[BackgroundNotificationChannel.PRIVATE_IM])

            gate.countDown()
            runBlocking { host.awaitPendingToneRotations() }

            assertEquals(
                "Reverting A -> B -> A must perform zero OS channel rotations",
                initialRev,
                host.notificationChannelRevisions.value[BackgroundNotificationChannel.PRIVATE_IM],
            )
            val channelAfter = nm.getNotificationChannel(initialChannelId)
            assertNotNull("Original versioned channel must remain intact", channelAfter)
            assertTrue("canBypassDnd() must remain enabled after zero-rotation revert", channelAfter!!.canBypassDnd())
            assertEquals(toneA, host.prefs.notificationToneUri(BackgroundNotificationChannel.PRIVATE_IM.channelId))
            assertFalse(
                "PRIVATE_IM must not be recorded in dndOverrideLostChannelIds",
                BackgroundNotificationChannel.PRIVATE_IM.channelId in host.dndOverrideLostChannelIds.value,
            )
            assertTrue("Active tone A SAF grant must remain persisted", hasPersistedReadGrant(app, toneA.toUri()))
            assertFalse("Discarded intermediate tone B SAF grant must be released", hasPersistedReadGrant(app, toneB.toUri()))
        } finally {
            host.scope.cancel()
            ioDispatcher.close()
            val _ = executor.shutdownNow()
        }
    }

    @Test
    fun failedAndUnrelatedDebugSettingMutationsPreserveQueuedToneUpdateAndSafGrants() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val host = createHost("debug_setting_failed_and_unrelated_race_test")
        host.backgroundNotifications.ensureChannelsRegistered()

        val executor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "debug-setting-race-io-test")
        }
        val ioDispatcher = executor.asCoroutineDispatcher()
        host.toneRotationDispatcher = ioDispatcher

        try {
            val toneA = "content://app.linkpoint.test.saf/debug_race/tone_a.ogg"
            val toneB = "content://app.linkpoint.test.saf/debug_race/tone_b.ogg"
            listOf(toneA, toneB).forEach { persistReadGrant(app, it.toUri()) }

            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, toneA)
            runBlocking { host.awaitPendingToneRotations() }
            assertEquals(2, host.notificationChannelRevisions.value[BackgroundNotificationChannel.PRIVATE_IM])

            // Gate worker and queue a tone update to toneB.
            val gate = CountDownLatch(1)
            val _ = executor.submit { val _ = gate.await(10, TimeUnit.SECONDS) }

            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, toneB)
            assertEquals(toneB, host.notificationToneUris.value[BackgroundNotificationChannel.PRIVATE_IM])

            // Race against failing writeDebugSetting, resetDebugSetting, and restoreDebugSettingRollback.
            val failedWrite = host.writeDebugSetting(
                "notify_tone_${BackgroundNotificationChannel.PRIVATE_IM.channelId}",
                TypedPrefValue.IntVal(42),
            )
            assertTrue("Type-mismatched debug write must fail", failedWrite is DebugSettingWriteResult.Failure)

            val failedReset = host.resetDebugSetting("nonexistent_forbidden_debug_key")
            assertTrue("Unknown debug reset must fail", failedReset is DebugSettingResetResult.Failure)

            val failedRollback = host.restoreDebugSettingRollback(
                DebugSettingRollback(
                    key = "nonexistent_forbidden_debug_key",
                    category = SettingsCategory.SOCIAL_AO,
                    valueType = PrefValueType.STRING,
                    previousValue = TypedPrefValue.StringVal("ignored"),
                ),
            )
            assertFalse("Unknown debug rollback must return false", failedRollback)

            // Also race against an unrelated successful debug-setting mutation.
            val unrelatedWrite = host.writeDebugSetting(
                "draw_distance_meters",
                TypedPrefValue.FloatVal(160f),
            )
            assertTrue("Unrelated debug write should succeed", unrelatedWrite is DebugSettingWriteResult.Success)
            assertEquals(
                "Unrelated debug write must not clobber optimistic queued tone URI",
                toneB,
                host.notificationToneUris.value[BackgroundNotificationChannel.PRIVATE_IM],
            )

            gate.countDown()
            runBlocking { host.awaitPendingToneRotations() }

            // Queued toneB update must have completed cleanly with Prefs, StateFlow, OS channel, and SAF grants aligned.
            assertEquals(3, host.notificationChannelRevisions.value[BackgroundNotificationChannel.PRIVATE_IM])
            assertEquals(toneB, host.notificationToneUris.value[BackgroundNotificationChannel.PRIVATE_IM])
            assertEquals(toneB, host.prefs.notificationToneUri(BackgroundNotificationChannel.PRIVATE_IM.channelId))
            assertNotNull(nm.getNotificationChannel("private_im_v3"))
            assertTrue("Queued tone B SAF grant must remain persisted", hasPersistedReadGrant(app, toneB.toUri()))
            assertFalse("Replaced tone A SAF grant must be released", hasPersistedReadGrant(app, toneA.toUri()))
        } finally {
            host.scope.cancel()
            ioDispatcher.close()
            val _ = executor.shutdownNow()
        }
    }
}
