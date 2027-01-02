package app.linkpoint.viewer.notifications

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.ImThreadSnooze
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.notifyPrivateIm
import app.linkpoint.viewer.data.setNotificationChannelRevision
import app.linkpoint.viewer.data.setNotificationToneUri
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioPluralsKey
import app.linkpoint.viewer.mediaaudio.MediaAudioResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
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
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ImSnoozeReminderSchedulerRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application
    private lateinit var nm: NotificationManager
    private lateinit var prefs: Prefs
    private var activeHost: ViewerHost? = null

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        nm = app.getSystemService(NotificationManager::class.java)!!
        prefs = Prefs(app)
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        activeHost = null
        ImSnoozeReminderScheduler.foregroundChimeInvokerForTest = null
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { 0 },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.ic_dialog_info },
            hostOrNullProvider = { activeHost },
        )
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { android.R.string.ok },
            pluralProvider = { 0 },
            drawableProvider = { android.R.drawable.ic_dialog_info },
            mipmapProvider = { android.R.drawable.ic_dialog_info },
        )
        MediaAudioHostBridge.install(
            resourceProvider = object : MediaAudioResourceProvider {
                override fun stringResId(key: MediaAudioStringKey): Int = android.R.string.ok
                override fun pluralsResId(key: MediaAudioPluralsKey): Int = 0
            },
        )
        clearState()
    }

    @After
    fun tearDown() {
        ImSnoozeReminderScheduler.foregroundChimeInvokerForTest = null
        activeHost?.let { host ->
            host.session.setDoNotDisturb(false)
            if (host.appInForeground.value) {
                host.onActivityStopped()
            }
            host.logoutJob?.cancel()
            host.close()
        }
        activeHost = null
        clearState()
    }

    private fun clearState() {
        nm.cancelAll()
        for (channel in nm.notificationChannels.orEmpty()) {
            nm.deleteNotificationChannel(channel.id)
        }
        for (group in nm.notificationChannelGroups.orEmpty()) {
            nm.deleteNotificationChannelGroup(group.id)
        }
        prefs.notifyPrivateIm = true
        prefs.setNotificationToneUri(BackgroundNotificationChannel.PRIVATE_IM.channelId, null)
        prefs.setNotificationChannelRevision(BackgroundNotificationChannel.PRIVATE_IM.channelId, 1)
    }

    private fun sampleSnooze(
        peerId: UUID = UUID.randomUUID(),
        accountScope: String = "agni_test_user",
        snoozeUntilMs: Long = System.currentTimeMillis() - 1_000L,
    ): ImThreadSnooze = ImThreadSnooze(
        peerId = peerId,
        peerName = "Alice Resident",
        preview = "Follow up on parcel build",
        snoozeUntilMs = snoozeUntilMs,
        snoozedAtMs = snoozeUntilMs - 60_000L,
        accountScope = accountScope,
    )

    @Test
    fun deliverSnoozeNotificationObeysPrivateImToggleBusyMutedAndForegroundVsBackgroundRouting() {
        val host = ViewerHost(app = app, prefs = prefs)
        activeHost = host
        val shadowNm = Shadows.shadowOf(nm)
        val peerId = UUID.randomUUID()
        val snooze = sampleSnooze(peerId = peerId)

        var chimeCount = 0
        ImSnoozeReminderScheduler.foregroundChimeInvokerForTest = { chimeCount++ }

        // 1. Private IM toggle disabled -> suppressed.
        prefs.notifyPrivateIm = false
        host.onActivityStarted()
        assertFalse(ImSnoozeReminderScheduler.deliverSnoozeNotification(app, snooze))
        assertEquals(0, chimeCount)
        assertTrue(shadowNm.allNotifications.isEmpty())
        prefs.notifyPrivateIm = true

        // 2. Busy / DND active -> suppressed.
        host.session.setDoNotDisturb(true)
        assertFalse(ImSnoozeReminderScheduler.deliverSnoozeNotification(app, snooze))
        assertEquals(0, chimeCount)
        assertTrue(shadowNm.allNotifications.isEmpty())
        host.session.setDoNotDisturb(false)

        // 3. Muted sender -> suppressed.
        @Suppress("UNCHECKED_CAST")
        val mutedIdsFlow = host.session.mutedIds as MutableStateFlow<Set<UUID>>
        mutedIdsFlow.value = setOf(peerId)
        assertFalse(ImSnoozeReminderScheduler.deliverSnoozeNotification(app, snooze))
        assertEquals(0, chimeCount)
        assertTrue(shadowNm.allNotifications.isEmpty())
        mutedIdsFlow.value = emptySet()

        // 4. Foreground + enabled + not Busy + not muted -> foreground chime + silent shade alert.
        assertTrue(ImSnoozeReminderScheduler.deliverSnoozeNotification(app, snooze))
        assertEquals(1, chimeCount)
        assertEquals(1, shadowNm.allNotifications.size)
        val fgNotif = shadowNm.allNotifications.single()
        assertEquals(NotificationCompat.GROUP_ALERT_SUMMARY, NotificationCompat.getGroupAlertBehavior(fgNotif))

        // 5. Background -> skips foreground chime and posts audible alert.
        nm.cancelAll()
        host.onActivityStopped()
        assertTrue(ImSnoozeReminderScheduler.deliverSnoozeNotification(app, snooze))
        assertEquals(1, chimeCount)
        assertEquals(1, shadowNm.allNotifications.size)
        val bgNotif = shadowNm.allNotifications.single()
        assertEquals(NotificationCompat.GROUP_ALERT_ALL, NotificationCompat.getGroupAlertBehavior(bgNotif))
    }

    @Test
    fun coldStartDeliveryUsesPerAccountChannelAndStoredSilentOrCustomTone() {
        // Cold start: activeHost == null.
        val customTone = "content://media/internal/audio/media/55"
        val profile = SavedAccountProfile(
            gridKey = "agni",
            gridLabel = "Second Life",
            residentName = "Jordan Resident",
            notificationToneUri = customTone,
            useDistinctNotificationGroup = true,
        )
        val _ = prefs.upsertSavedAccount(profile)
        val scope = prefs.canonicalAccountScope(profile.gridKey, profile.residentName)
        val snooze = sampleSnooze(accountScope = scope)

        assertTrue(ImSnoozeReminderScheduler.deliverSnoozeNotification(app, snooze))
        val expectedChannelId = BackgroundNotificationChannel.PRIVATE_IM.accountScopedChannelId(scope, 1)
        val posted = Shadows.shadowOf(nm).allNotifications.single()
        assertEquals(expectedChannelId, posted.channelId)
        val channel = nm.getNotificationChannel(expectedChannelId)
        assertNotNull(channel)
        assertEquals(BackgroundNotificationChannel.accountGroupId(scope), channel!!.group)

        // Also verify cold-start Silent tone on global channel when distinct group is disabled.
        nm.cancelAll()
        nm.deleteNotificationChannel(expectedChannelId)
        val _ = prefs.upsertSavedAccount(profile.copy(useDistinctNotificationGroup = false))
        prefs.setNotificationToneUri(
            BackgroundNotificationChannel.PRIVATE_IM.channelId,
            Prefs.NOTIFICATION_TONE_SILENT,
        )
        assertTrue(ImSnoozeReminderScheduler.deliverSnoozeNotification(app, snooze))
        val globalNotif = Shadows.shadowOf(nm).allNotifications.single()
        assertEquals("private_im_v1", globalNotif.channelId)
        val globalChannel = nm.getNotificationChannel("private_im_v1")
        assertNotNull(globalChannel)
        assertNull(globalChannel!!.sound)
    }

    @Test
    fun receiverStillUnsnoozesThreadWhenNotificationDeliveryIsSuppressed() = runBlocking {
        prefs.notifyPrivateIm = false
        val store = ImSnoozeReminderScheduler.defaultStore(app)
        val peerId = UUID.randomUUID()
        val scope = "agni_receiver_suppressed"
        val nowMs = System.currentTimeMillis()
        val snooze = sampleSnooze(
            peerId = peerId,
            accountScope = scope,
            snoozeUntilMs = nowMs - 2_000L,
        )
        val _ = store.snoozeThread(scope, snooze)
        assertNotNull(store.load(scope).snoozedThreads[peerId])

        val intent = Intent(app, ImSnoozeReminderReceiver::class.java).apply {
            action = ImSnoozeReminderReceiver.ACTION_FIRE_IM_SNOOZE
            putExtra(ImSnoozeReminderReceiver.EXTRA_ACCOUNT_SCOPE, scope)
            putExtra(ImSnoozeReminderReceiver.EXTRA_PEER_ID, peerId.toString())
            putExtra(ImSnoozeReminderReceiver.EXTRA_PEER_NAME, snooze.peerName)
            putExtra(ImSnoozeReminderReceiver.EXTRA_PREVIEW, snooze.preview)
            putExtra(ImSnoozeReminderReceiver.EXTRA_SNOOZE_UNTIL_MS, snooze.snoozeUntilMs)
        }
        ImSnoozeReminderReceiver.handleSnoozeAlarmWork(app, intent)

        assertTrue(Shadows.shadowOf(nm).allNotifications.isEmpty())
        assertNull(store.load(scope).snoozedThreads[peerId])
    }
}
