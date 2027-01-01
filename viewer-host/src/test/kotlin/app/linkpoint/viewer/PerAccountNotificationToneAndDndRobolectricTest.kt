package app.linkpoint.viewer

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.provider.Settings
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.accountNotificationChannelRevision
import app.linkpoint.viewer.data.dndOverrideLostChannelIds
import app.linkpoint.viewer.data.setNotificationToneUri
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioPluralsKey
import app.linkpoint.viewer.mediaaudio.MediaAudioResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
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
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PerAccountNotificationToneAndDndRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application
    private lateinit var nm: NotificationManager

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        nm = app.getSystemService(NotificationManager::class.java)!!
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { 0 },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.ic_dialog_info },
        )
        MediaAudioHostBridge.install(
            resourceProvider = object : MediaAudioResourceProvider {
                override fun stringResId(key: MediaAudioStringKey): Int = android.R.string.ok
                override fun pluralsResId(key: MediaAudioPluralsKey): Int = 0
            },
        )
        clearNotificationChannelsAndGrants()
    }

    @After
    fun tearDown() {
        clearNotificationChannelsAndGrants()
    }

    private fun clearNotificationChannelsAndGrants() {
        for (channel in nm.notificationChannels.orEmpty()) {
            nm.deleteNotificationChannel(channel.id)
        }
        for (group in nm.notificationChannelGroups.orEmpty()) {
            nm.deleteNotificationChannelGroup(group.id)
        }
        val cr = app.contentResolver
        for (perm in cr.persistedUriPermissions.toList()) {
            val flags = (if (perm.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                (if (perm.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
            if (flags != 0) {
                val _ = runCatching { cr.releasePersistableUriPermission(perm.uri, flags) }
            }
        }
    }

    private fun createReadableToneUri(name: String): String {
        val file = File(app.cacheDir, "$name.ogg")
        file.writeBytes(byteArrayOf(0x4F, 0x67, 0x67, 0x53))
        return file.toURI().toString()
    }

    private fun createHost(
        name: String = "per_acct_notif_${UUID.randomUUID()}",
        toneDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
    ): ViewerHost {
        val sp = app.getSharedPreferences(name, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        return ViewerHost(app, prefs).apply {
            toneRotationDispatcher = toneDispatcher
        }
    }

    @Test
    fun globalToneChangePropagatesToInheritingAccountsAndPreservesExplicitOverrides() = runBlocking {
        val host = createHost()
        try {
            val inheritingProfile = host.saveAccountProfile(Grid.AGNI, "Maya Linden")!!
            val overriddenProfile = host.saveAccountProfile(Grid.AGNI, "Storebot Resident")!!
            val overrideTone = createReadableToneUri("override_99")
            host.updateSavedAccountIdentity(
                profile = overriddenProfile,
                notificationToneUri = overrideTone,
                useDistinctNotificationGroup = true,
            )
            host.awaitPendingToneRotations()

            val inheritingScope = host.prefs.canonicalAccountScope(inheritingProfile.gridKey, inheritingProfile.residentName)
            val overriddenScope = host.prefs.canonicalAccountScope(overriddenProfile.gridKey, overriddenProfile.residentName)
            val inheritingRevBefore = host.prefs.accountNotificationChannelRevision(
                inheritingScope,
                BackgroundNotificationChannel.PRIVATE_IM.channelId,
            )
            val overriddenRevBefore = host.prefs.accountNotificationChannelRevision(
                overriddenScope,
                BackgroundNotificationChannel.PRIVATE_IM.channelId,
            )

            // Changing global PRIVATE_IM tone rotates both global and inheriting account channels,
            // while leaving the explicitly overridden account untouched.
            val newGlobalTone = createReadableToneUri("global_42")
            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, newGlobalTone)
            host.awaitPendingToneRotations()

            val inheritingRevAfter = host.prefs.accountNotificationChannelRevision(
                inheritingScope,
                BackgroundNotificationChannel.PRIVATE_IM.channelId,
            )
            val overriddenRevAfter = host.prefs.accountNotificationChannelRevision(
                overriddenScope,
                BackgroundNotificationChannel.PRIVATE_IM.channelId,
            )
            assertEquals(inheritingRevBefore + 1, inheritingRevAfter)
            assertEquals(overriddenRevBefore, overriddenRevAfter)

            val inheritingChannel = nm.getNotificationChannel(
                BackgroundNotificationChannel.PRIVATE_IM.accountScopedChannelId(inheritingScope, inheritingRevAfter),
            )
            assertNotNull(inheritingChannel)
            assertEquals(newGlobalTone.toUri(), inheritingChannel?.sound)

            val overriddenChannel = nm.getNotificationChannel(
                BackgroundNotificationChannel.PRIVATE_IM.accountScopedChannelId(overriddenScope, overriddenRevAfter),
            )
            assertNotNull(overriddenChannel)
            assertEquals(overrideTone.toUri(), overriddenChannel?.sound)

            // Switching global PRIVATE_IM to Silent propagates null sound to inheriting account only.
            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, Prefs.NOTIFICATION_TONE_SILENT)
            host.awaitPendingToneRotations()

            val silentRev = host.prefs.accountNotificationChannelRevision(
                inheritingScope,
                BackgroundNotificationChannel.PRIVATE_IM.channelId,
            )
            assertEquals(inheritingRevAfter + 1, silentRev)
            val silentChannel = nm.getNotificationChannel(
                BackgroundNotificationChannel.PRIVATE_IM.accountScopedChannelId(inheritingScope, silentRev),
            )
            assertNotNull(silentChannel)
            assertNull(silentChannel?.sound)
            assertEquals(overriddenRevBefore, host.prefs.accountNotificationChannelRevision(overriddenScope, BackgroundNotificationChannel.PRIVATE_IM.channelId))
        } finally {
            host.close()
        }
    }

    @Test
    fun buildChannelSettingsIntentTargetsAccountScopedChannelWhenScopeProvided() {
        val accountScope = "agni_maya_linden"
        val scopedIntent = BackgroundNotificationManager.buildChannelSettingsIntent(
            packageName = app.packageName,
            channel = BackgroundNotificationChannel.VIP_FRIEND_IM,
            revision = 3,
            accountScope = accountScope,
        )
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, scopedIntent.action)
        assertEquals(
            BackgroundNotificationChannel.VIP_FRIEND_IM.accountScopedChannelId(accountScope, 3),
            scopedIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID),
        )

        val globalFallbackIntent = BackgroundNotificationManager.buildChannelSettingsIntent(
            packageName = app.packageName,
            channel = BackgroundNotificationChannel.RADAR_ALERTS,
            revision = 2,
            accountScope = accountScope,
        )
        assertEquals(
            BackgroundNotificationChannel.RADAR_ALERTS.versionedChannelId(2),
            globalFallbackIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID),
        )

        val noScopeIntent = BackgroundNotificationManager.buildChannelSettingsIntent(
            packageName = app.packageName,
            channel = BackgroundNotificationChannel.VIP_FRIEND_IM,
            revision = 3,
        )
        assertEquals(
            BackgroundNotificationChannel.VIP_FRIEND_IM.versionedChannelId(3),
            noScopeIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID),
        )
    }

    @Test
    fun canChannelBypassDndAndActiveChannelCanBypassDndInspectActiveAccountChannelAndClearLostKeys() = runBlocking {
        val host = createHost()
        try {
            host.prefs.gridKey = Grid.AGNI.key
            host.prefs.rememberedName = "Maya Linden"
            val profile = host.saveAccountProfile(Grid.AGNI, "Maya Linden")!!
            val scope = host.prefs.canonicalAccountScope(profile.gridKey, profile.residentName)

            val vipChannelId = BackgroundNotificationChannel.VIP_FRIEND_IM.accountScopedChannelId(scope, 1)
            val vipChannel = nm.getNotificationChannel(vipChannelId)!!
            assertFalse(host.activeChannelCanBypassDnd(BackgroundNotificationChannel.VIP_FRIEND_IM))
            assertFalse(host.backgroundNotifications.canChannelBypassDnd(BackgroundNotificationChannel.VIP_FRIEND_IM))

            vipChannel.setBypassDnd(true)
            nm.createNotificationChannel(vipChannel)

            assertTrue(host.activeChannelCanBypassDnd(BackgroundNotificationChannel.VIP_FRIEND_IM))
            assertTrue(host.backgroundNotifications.canChannelBypassDnd(BackgroundNotificationChannel.VIP_FRIEND_IM))

            // Changing tone rotates the account VIP channel and records the acct_<scope>_vip_friend_im key.
            host.setNotificationTone(BackgroundNotificationChannel.VIP_FRIEND_IM, createReadableToneUri("vip_77"))
            host.awaitPendingToneRotations()

            val expectedLogicalKey = BackgroundNotificationChannel.VIP_FRIEND_IM.accountScopedLogicalKey(scope)
            assertTrue(expectedLogicalKey in host.dndOverrideLostChannelIds.value)
            assertFalse(host.activeChannelKeyCanBypassDnd(expectedLogicalKey))

            // Re-enabling DND bypass on the rotated account channel clears the lost key on refresh.
            val rotatedRev = host.prefs.accountNotificationChannelRevision(scope, BackgroundNotificationChannel.VIP_FRIEND_IM.channelId)
            val rotatedChannel = nm.getNotificationChannel(
                BackgroundNotificationChannel.VIP_FRIEND_IM.accountScopedChannelId(scope, rotatedRev),
            )!!
            rotatedChannel.setBypassDnd(true)
            nm.createNotificationChannel(rotatedChannel)

            assertTrue(host.activeChannelKeyCanBypassDnd(expectedLogicalKey))
            host.refreshDndOverrideLostChannels()
            assertFalse(expectedLogicalKey in host.dndOverrideLostChannelIds.value)
            assertFalse(expectedLogicalKey in host.prefs.dndOverrideLostChannelIds())
        } finally {
            host.close()
        }
    }

    @Test
    fun reconcilerRotatesMismatchedPerAccountChannelsAgainstEffectiveExpectedTones() = runBlocking {
        val host = createHost()
        try {
            val inheritingProfile = host.saveAccountProfile(Grid.AGNI, "Maya Linden")!!
            val overriddenProfile = host.saveAccountProfile(Grid.AGNI, "Storebot Resident")!!
            val overrideTone = createReadableToneUri("override_88")
            host.updateSavedAccountIdentity(
                profile = overriddenProfile,
                notificationToneUri = overrideTone,
                useDistinctNotificationGroup = true,
            )
            host.awaitPendingToneRotations()

            val inheritingScope = host.prefs.canonicalAccountScope(inheritingProfile.gridKey, inheritingProfile.residentName)
            val overriddenScope = host.prefs.canonicalAccountScope(overriddenProfile.gridKey, overriddenProfile.residentName)

            // Simulate backup restore writing a new global PRIVATE_IM tone directly to Prefs without rotating OS channels.
            val restoredGlobalTone = createReadableToneUri("restored_55")
            host.prefs.setNotificationToneUri(BackgroundNotificationChannel.PRIVATE_IM.channelId, restoredGlobalTone)
            val inheritingRevBefore = host.prefs.accountNotificationChannelRevision(
                inheritingScope,
                BackgroundNotificationChannel.PRIVATE_IM.channelId,
            )
            val overriddenRevBefore = host.prefs.accountNotificationChannelRevision(
                overriddenScope,
                BackgroundNotificationChannel.PRIVATE_IM.channelId,
            )

            // Enable DND bypass on the inheriting account channel before reconciliation.
            val priorInheritingChannel = nm.getNotificationChannel(
                BackgroundNotificationChannel.PRIVATE_IM.accountScopedChannelId(inheritingScope, inheritingRevBefore),
            )!!
            priorInheritingChannel.setBypassDnd(true)
            nm.createNotificationChannel(priorInheritingChannel)

            val result = NotificationChannelSoundReconciler.reconcileAll(
                context = app,
                prefs = host.prefs,
            )

            val inheritingKey = BackgroundNotificationChannel.PRIVATE_IM.accountScopedLogicalKey(inheritingScope)
            val overriddenKey = BackgroundNotificationChannel.PRIVATE_IM.accountScopedLogicalKey(overriddenScope)
            assertEquals(inheritingRevBefore + 1, result.rotatedAccountBackgroundChannels[inheritingKey])
            assertFalse(overriddenKey in result.rotatedAccountBackgroundChannels)
            assertTrue(inheritingKey in result.dndOverrideLostChannelIds)

            val reconciledChannel = nm.getNotificationChannel(
                BackgroundNotificationChannel.PRIVATE_IM.accountScopedChannelId(inheritingScope, inheritingRevBefore + 1),
            )
            assertNotNull(reconciledChannel)
            assertEquals(restoredGlobalTone.toUri(), reconciledChannel?.sound)
            assertEquals(overriddenRevBefore, host.prefs.accountNotificationChannelRevision(overriddenScope, BackgroundNotificationChannel.PRIVATE_IM.channelId))
        } finally {
            host.close()
        }
    }

    @Test
    fun audioVoiceDomainResolvesForegroundToneAndSilentSuppressionPerAccountScope() = runBlocking {
        val host = createHost()
        try {
            host.onActivityStarted()
            host.prefs.gridKey = Grid.AGNI.key
            host.prefs.rememberedName = "Maya Linden"
            val primaryProfile = host.saveAccountProfile(Grid.AGNI, "Maya Linden")!!
            val altProfile = host.saveAccountProfile(Grid.AGNI, "Storebot Resident")!!
            val altCustomTone = "content://media/internal/audio/media/303"

            host.updateSavedAccountIdentity(
                profile = primaryProfile,
                notificationToneUri = Prefs.NOTIFICATION_TONE_SILENT,
                useDistinctNotificationGroup = true,
            )
            host.updateSavedAccountIdentity(
                profile = altProfile,
                notificationToneUri = altCustomTone,
                useDistinctNotificationGroup = true,
            )
            host.awaitPendingToneRotations()

            host.setAudio {
                it.copy(
                    uiSoundsOn = true,
                    imAndGroupSoundsOn = true,
                    mutedUiSoundEffects = emptySet(),
                    customUiSoundUuids = emptyMap(),
                )
            }

            // Primary account has Silent override -> dispatchUiSound suppresses foreground IM chime.
            val primaryPlayed = mutableListOf<UiSoundEffect>()
            host.uiSoundPolicy.resetCooldowns()
            host.dispatchUiSound(
                effect = UiSoundEffect.IM_RECEIVED,
                play = { effect, _, _, _ ->
                    primaryPlayed += effect
                    true
                },
            )
            assertEquals(emptyList<UiSoundEffect>(), primaryPlayed)

            // Companion alt account has custom tone override -> dispatchUiSound plays foreground IM chime.
            val altPlayed = mutableListOf<UiSoundEffect>()
            host.uiSoundPolicy.resetCooldowns()
            host.dispatchUiSound(
                effect = UiSoundEffect.IM_RECEIVED,
                accountScope = altProfile.normalizedIdentity(),
                play = { effect, _, _, _ ->
                    altPlayed += effect
                    true
                },
            )
            assertEquals(listOf(UiSoundEffect.IM_RECEIVED), altPlayed)
        } finally {
            host.close()
        }
    }

    @Test
    fun updateSavedAccountIdentityRunsChannelRotationsOffMainThreadAndUpdatesDndLostState() = runBlocking {
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-tone-rotation-worker")
        }
        val workerDispatcher = executor.asCoroutineDispatcher()
        val host = createHost(toneDispatcher = workerDispatcher)
        try {
            host.backgroundNotifications.ensureChannelsRegistered()
            host.awaitPendingToneRotations()
            val profile = host.saveAccountProfile(Grid.AGNI, "Maya Linden")!!
            val scope = host.prefs.canonicalAccountScope(profile.gridKey, profile.residentName)
            val initialVipChannel = nm.getNotificationChannel(
                BackgroundNotificationChannel.VIP_FRIEND_IM.accountScopedChannelId(scope, 1),
            )!!
            initialVipChannel.setBypassDnd(true)
            nm.createNotificationChannel(initialVipChannel)
            org.robolectric.Shadows.shadowOf(Looper.getMainLooper()).idle()

            val ranOnMainThread = AtomicBoolean(false)
            // Schedule a barrier on the worker thread so updateSavedAccountIdentity cannot complete
            // its rotation synchronously on the caller/main thread.
            val releaseWorker = java.util.concurrent.CountDownLatch(1)
            val workerStarted = java.util.concurrent.CountDownLatch(1)
            executor.execute {
                workerStarted.countDown()
                val _ = releaseWorker.await(5, java.util.concurrent.TimeUnit.SECONDS)
            }
            assertTrue(workerStarted.await(5, java.util.concurrent.TimeUnit.SECONDS))

            host.updateSavedAccountIdentity(
                profile = profile,
                notificationToneUri = createReadableToneUri("identity_505"),
                useDistinctNotificationGroup = true,
            )

            // Immediately after returning on the caller thread, revision must still be 1 (no main-thread IPC).
            assertEquals(
                1,
                host.prefs.accountNotificationChannelRevision(scope, BackgroundNotificationChannel.VIP_FRIEND_IM.channelId),
            )

            // Record thread identity when worker runs.
            executor.execute {
                ranOnMainThread.set(Looper.myLooper() == Looper.getMainLooper())
            }
            releaseWorker.countDown()
            host.awaitPendingToneRotations()

            assertFalse(ranOnMainThread.get())
            assertEquals(
                2,
                host.prefs.accountNotificationChannelRevision(scope, BackgroundNotificationChannel.VIP_FRIEND_IM.channelId),
            )
            val expectedKey = BackgroundNotificationChannel.VIP_FRIEND_IM.accountScopedLogicalKey(scope)
            assertTrue(expectedKey in host.dndOverrideLostChannelIds.value)
        } finally {
            host.close()
            workerDispatcher.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun safUriGrantReleaserRetainsSavedAccountToneContentUris() = runBlocking {
        val host = createHost()
        try {
            val altToneUri = "content://app.linkpoint.test.saf/tones/alt_chime.ogg"
            val parsedUri = altToneUri.toUri()
            app.contentResolver.takePersistableUriPermission(parsedUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)

            val profile = host.saveAccountProfile(Grid.AGNI, "Storebot Resident")!!
            host.updateSavedAccountIdentity(
                profile = profile,
                notificationToneUri = altToneUri,
                useDistinctNotificationGroup = true,
            )
            host.awaitPendingToneRotations()

            assertTrue(host.safUriGrantReleaser.isStillReferenced(altToneUri))
            assertEquals(0, host.safUriGrantReleaser.reconcileOrphanedReadGrants())
            assertTrue(
                app.contentResolver.persistedUriPermissions.any { it.uri == parsedUri && it.isReadPermission },
            )
        } finally {
            host.close()
        }
    }
}
