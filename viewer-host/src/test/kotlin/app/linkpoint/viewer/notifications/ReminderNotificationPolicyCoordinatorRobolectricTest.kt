package app.linkpoint.viewer.notifications

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.provider.Settings
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.AndroidBackgroundNotificationPoster
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.RetiredNotificationChannelCleanupQueue
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.accountNotificationChannelRevision
import app.linkpoint.viewer.data.notificationChannelRevision
import app.linkpoint.viewer.data.retiredNotificationChannelIds
import app.linkpoint.viewer.data.setAccountNotificationChannelRevision
import app.linkpoint.viewer.data.setNotificationChannelRevision
import app.linkpoint.viewer.data.setNotificationToneUri
import app.linkpoint.viewer.data.setRetiredNotificationChannelIds
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioPluralsKey
import app.linkpoint.viewer.mediaaudio.MediaAudioResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import org.junit.After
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
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ReminderNotificationPolicyCoordinatorRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application
    private lateinit var nm: NotificationManager
    private lateinit var prefs: Prefs

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        nm = app.getSystemService(NotificationManager::class.java)!!
        prefs = Prefs(app)
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { 0 },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.ic_dialog_info },
            hostOrNullProvider = { null },
        )
        MediaAudioHostBridge.install(
            resourceProvider = object : MediaAudioResourceProvider {
                override fun stringResId(key: MediaAudioStringKey): Int = android.R.string.ok
                override fun pluralsResId(key: MediaAudioPluralsKey): Int = 0
            },
        )
        clearChannelsAndPrefs()
    }

    @After
    fun tearDown() {
        clearChannelsAndPrefs()
    }

    private fun clearChannelsAndPrefs() {
        nm.cancelAll()
        for (channel in nm.notificationChannels.orEmpty()) {
            nm.deleteNotificationChannel(channel.id)
        }
        for (group in nm.notificationChannelGroups.orEmpty()) {
            nm.deleteNotificationChannelGroup(group.id)
        }
        prefs.setRetiredNotificationChannelIds(emptySet())
        prefs.setNotificationToneUri(BackgroundNotificationChannel.EVENT_REMINDERS.channelId, null)
        prefs.setNotificationToneUri(BackgroundNotificationChannel.PRIVATE_IM.channelId, null)
        prefs.setNotificationChannelRevision(BackgroundNotificationChannel.EVENT_REMINDERS.channelId, 1)
        prefs.setNotificationChannelRevision(BackgroundNotificationChannel.PRIVATE_IM.channelId, 1)
    }

    @Test
    fun deliverEvaluatesDisabledBusyMutedForegroundBackgroundAndPermissionInFixedOrder() {
        var chimeCount = 0
        val postedSilentFlags = mutableListOf<Boolean>()

        // 1. Disabled takes precedence over Busy and Muted.
        val disabled = ReminderNotificationPolicyCoordinator.deliver(
            isEnabled = false,
            isBusy = true,
            isMuted = true,
            isInForeground = true,
            playForegroundChime = { chimeCount++ },
            postNotification = { silent ->
                postedSilentFlags += silent
                true
            },
        )
        assertEquals(ReminderDeliveryResult.SUPPRESSED_DISABLED, disabled)
        assertFalse(disabled.isDelivered)
        assertEquals(0, chimeCount)
        assertTrue(postedSilentFlags.isEmpty())

        // 2. Busy takes precedence over Muted.
        val busy = ReminderNotificationPolicyCoordinator.deliver(
            isEnabled = true,
            isBusy = true,
            isMuted = true,
            isInForeground = true,
            playForegroundChime = { chimeCount++ },
            postNotification = { silent ->
                postedSilentFlags += silent
                true
            },
        )
        assertEquals(ReminderDeliveryResult.SUPPRESSED_BUSY, busy)
        assertFalse(busy.isDelivered)
        assertEquals(0, chimeCount)
        assertTrue(postedSilentFlags.isEmpty())

        // 3. Muted suppresses both foreground chime and notification.
        val muted = ReminderNotificationPolicyCoordinator.deliver(
            isEnabled = true,
            isBusy = false,
            isMuted = true,
            isInForeground = true,
            playForegroundChime = { chimeCount++ },
            postNotification = { silent ->
                postedSilentFlags += silent
                true
            },
        )
        assertEquals(ReminderDeliveryResult.SUPPRESSED_MUTED, muted)
        assertFalse(muted.isDelivered)
        assertEquals(0, chimeCount)
        assertTrue(postedSilentFlags.isEmpty())

        // 4. Foreground plays chime once and posts silent shade notification.
        val foreground = ReminderNotificationPolicyCoordinator.deliver(
            isEnabled = true,
            isBusy = false,
            isMuted = false,
            isInForeground = true,
            playForegroundChime = { chimeCount++ },
            postNotification = { silent ->
                postedSilentFlags += silent
                true
            },
        )
        assertEquals(ReminderDeliveryResult.FOREGROUND_CHIME, foreground)
        assertTrue(foreground.isDelivered)
        assertEquals(1, chimeCount)
        assertEquals(listOf(true), postedSilentFlags)

        // 5. Background skips chime and posts audible notification.
        val background = ReminderNotificationPolicyCoordinator.deliver(
            isEnabled = true,
            isBusy = false,
            isMuted = false,
            isInForeground = false,
            playForegroundChime = { chimeCount++ },
            postNotification = { silent ->
                postedSilentFlags += silent
                true
            },
        )
        assertEquals(ReminderDeliveryResult.BACKGROUND_NOTIFICATION, background)
        assertTrue(background.isDelivered)
        assertEquals(1, chimeCount)
        assertEquals(listOf(true, false), postedSilentFlags)

        // 6. Background with denied permission returns PERMISSION_DENIED.
        val denied = ReminderNotificationPolicyCoordinator.deliver(
            isEnabled = true,
            isBusy = false,
            isMuted = false,
            isInForeground = false,
            playForegroundChime = { chimeCount++ },
            postNotification = { false },
        )
        assertEquals(ReminderDeliveryResult.PERMISSION_DENIED, denied)
        assertFalse(denied.isDelivered)
        assertEquals(1, chimeCount)
    }

    @Test
    fun ensureChannelAppliesGlobalCustomAndSilentTonesOnColdStart() {
        val customTone = "content://media/internal/audio/media/42"
        prefs.setNotificationToneUri(BackgroundNotificationChannel.EVENT_REMINDERS.channelId, customTone)

        val customChannelId = ReminderNotificationPolicyCoordinator.ensureChannel(
            context = app,
            channel = BackgroundNotificationChannel.EVENT_REMINDERS,
            resolveSound = { uri -> uri?.toUri() },
        )
        assertEquals("event_reminders_v1", customChannelId)
        val createdCustom = nm.getNotificationChannel(customChannelId)
        assertNotNull(createdCustom)
        assertEquals(customTone.toUri(), createdCustom!!.sound)

        // Now verify Silent tone on a fresh revision.
        prefs.setNotificationChannelRevision(BackgroundNotificationChannel.EVENT_REMINDERS.channelId, 2)
        prefs.setNotificationToneUri(
            BackgroundNotificationChannel.EVENT_REMINDERS.channelId,
            Prefs.NOTIFICATION_TONE_SILENT,
        )

        val silentChannelId = ReminderNotificationPolicyCoordinator.ensureChannel(
            context = app,
            channel = BackgroundNotificationChannel.EVENT_REMINDERS,
            resolveSound = { Settings.System.DEFAULT_NOTIFICATION_URI },
        )
        assertEquals("event_reminders_v2", silentChannelId)
        val createdSilent = nm.getNotificationChannel(silentChannelId)
        assertNotNull(createdSilent)
        assertNull(createdSilent!!.sound)
    }

    @Test
    fun ensureChannelResolvesAccountScopedChannelWhenDistinctGroupEnabledAndFallsBackWhenDisabled() {
        val customAccountTone = "content://media/internal/audio/media/99"
        val profile = SavedAccountProfile(
            gridKey = "agni",
            gridLabel = "Second Life",
            residentName = "Maya Linden",
            notificationToneUri = customAccountTone,
            useDistinctNotificationGroup = true,
        )
        val _ = prefs.upsertSavedAccount(profile)
        val scope = prefs.canonicalAccountScope(profile.gridKey, profile.residentName)
        prefs.setAccountNotificationChannelRevision(scope, BackgroundNotificationChannel.PRIVATE_IM.channelId, 2)

        val scopedId = ReminderNotificationPolicyCoordinator.ensureChannel(
            context = app,
            channel = BackgroundNotificationChannel.PRIVATE_IM,
            accountScope = scope,
            resolveSound = { uri -> uri?.toUri() },
        )
        assertEquals(
            BackgroundNotificationChannel.PRIVATE_IM.accountScopedChannelId(scope, 2),
            scopedId,
        )
        val scopedChannel = nm.getNotificationChannel(scopedId)
        assertNotNull(scopedChannel)
        assertEquals(BackgroundNotificationChannel.accountGroupId(scope), scopedChannel!!.group)
        assertEquals(customAccountTone.toUri(), scopedChannel.sound)

        // Disabling distinct notification group falls back to the global channel.
        val _ = prefs.upsertSavedAccount(profile.copy(useDistinctNotificationGroup = false))
        val globalFallbackId = ReminderNotificationPolicyCoordinator.ensureChannel(
            context = app,
            channel = BackgroundNotificationChannel.PRIVATE_IM,
            accountScope = scope,
            resolveSound = { Settings.System.DEFAULT_NOTIFICATION_URI },
        )
        assertEquals("private_im_v1", globalFallbackId)
        val globalChannel = nm.getNotificationChannel(globalFallbackId)
        assertNotNull(globalChannel)
        assertNull(globalChannel!!.group)
    }

    @Test
    fun ensureChannelRotatesMismatchedGlobalAndAccountChannelsOnRestoreAndDrainsRetiredQueue() {
        val desiredTone = "content://media/internal/audio/media/77"
        val staleTone = "content://media/internal/audio/media/11"

        // Global channel rotation on restore sound mismatch.
        prefs.setNotificationChannelRevision(BackgroundNotificationChannel.EVENT_REMINDERS.channelId, 1)
        prefs.setNotificationToneUri(BackgroundNotificationChannel.EVENT_REMINDERS.channelId, desiredTone)
        val staleGlobal = NotificationChannel(
            "event_reminders_v1",
            "Event Reminders",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            setSound(staleTone.toUri(), AndroidBackgroundNotificationPoster.notificationAudioAttributes())
        }
        nm.createNotificationChannel(staleGlobal)

        val rotatedGlobalId = ReminderNotificationPolicyCoordinator.ensureChannel(
            context = app,
            channel = BackgroundNotificationChannel.EVENT_REMINDERS,
            resolveSound = { uri -> uri?.toUri() },
            reconcileSoundMismatch = true,
        )
        assertEquals("event_reminders_v2", rotatedGlobalId)
        assertEquals(2, prefs.notificationChannelRevision(BackgroundNotificationChannel.EVENT_REMINDERS.channelId))
        val rotatedGlobal = nm.getNotificationChannel(rotatedGlobalId)
        assertNotNull(rotatedGlobal)
        assertEquals(desiredTone.toUri(), rotatedGlobal!!.sound)
        assertNull(nm.getNotificationChannel("event_reminders_v1"))
        assertTrue(prefs.retiredNotificationChannelIds().isEmpty())

        // Account-scoped channel rotation on restore sound mismatch.
        val profile = SavedAccountProfile(
            gridKey = "agni",
            gridLabel = "Second Life",
            residentName = "Alex Resident",
            notificationToneUri = Prefs.NOTIFICATION_TONE_SILENT,
            useDistinctNotificationGroup = true,
        )
        val _ = prefs.upsertSavedAccount(profile)
        val scope = prefs.canonicalAccountScope(profile.gridKey, profile.residentName)
        prefs.setAccountNotificationChannelRevision(scope, BackgroundNotificationChannel.PRIVATE_IM.channelId, 1)
        val oldScopedId = BackgroundNotificationChannel.PRIVATE_IM.accountScopedChannelId(scope, 1)
        val staleScoped = NotificationChannel(
            oldScopedId,
            "Private IMs",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            setSound(staleTone.toUri(), AndroidBackgroundNotificationPoster.notificationAudioAttributes())
        }
        nm.createNotificationChannel(staleScoped)

        // Also seed an unrelated retired channel to verify drain executes.
        val orphanId = "private_im_v99"
        nm.createNotificationChannel(NotificationChannel(orphanId, "Old", NotificationManager.IMPORTANCE_HIGH))
        RetiredNotificationChannelCleanupQueue.retireChannel(
            context = app,
            channelId = orphanId,
            protectedChannelId = oldScopedId,
            prefs = prefs,
        )

        val rotatedScopedId = ReminderNotificationPolicyCoordinator.ensureChannel(
            context = app,
            channel = BackgroundNotificationChannel.PRIVATE_IM,
            accountScope = scope,
            resolveSound = { uri -> uri?.toUri() },
            reconcileSoundMismatch = true,
        )
        assertEquals(
            BackgroundNotificationChannel.PRIVATE_IM.accountScopedChannelId(scope, 2),
            rotatedScopedId,
        )
        assertEquals(2, prefs.accountNotificationChannelRevision(scope, BackgroundNotificationChannel.PRIVATE_IM.channelId))
        val rotatedScoped = nm.getNotificationChannel(rotatedScopedId)
        assertNotNull(rotatedScoped)
        assertNull(rotatedScoped!!.sound)
        assertNull(nm.getNotificationChannel(oldScopedId))
        assertNull(nm.getNotificationChannel(orphanId))
    }
}
