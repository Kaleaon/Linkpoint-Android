package app.linkpoint.viewer

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ProviderInfo
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.Settings
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.data.DebugSettingResetResult
import app.linkpoint.viewer.data.DebugSettingWriteResult
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountCodec
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.SettingsBackupDocument
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.TypedPrefValue
import app.linkpoint.viewer.data.accountNotificationChannelRevision
import app.linkpoint.viewer.data.addCustomGrid
import app.linkpoint.viewer.data.dndOverrideLostChannelIds
import app.linkpoint.viewer.data.setNotificationToneUri
import app.linkpoint.viewer.data.setRetiredNotificationChannelGroupIds
import app.linkpoint.viewer.data.setRetiredNotificationChannelIds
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
import org.robolectric.shadows.ShadowContentResolver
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
        val defaultPrefs = Prefs(app)
        defaultPrefs.setRetiredNotificationChannelIds(emptySet())
        defaultPrefs.setRetiredNotificationChannelGroupIds(emptySet())
    }

    private fun createReadableToneUri(name: String): String {
        val file = File(app.cacheDir, "$name.ogg")
        file.writeBytes(byteArrayOf(0x4F, 0x67, 0x67, 0x53))
        return file.toURI().toString()
    }

    private fun registerPersistedGrantToneProvider(authority: String = "app.linkpoint.test.saf") {
        val toneFile = File(app.cacheDir, "saf_tone_provider_test.ogg").apply {
            writeBytes(byteArrayOf(0x4F, 0x67, 0x67, 0x53))
        }
        val provider = object : ContentProvider() {
            override fun onCreate(): Boolean = true
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?,
            ): Cursor? = null

            override fun getType(uri: Uri): String = "audio/ogg"
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

            override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor {
                val hasGrant = app.contentResolver.persistedUriPermissions.any { perm ->
                    perm.uri == uri && perm.isReadPermission
                }
                if (!hasGrant) {
                    throw SecurityException("Missing persisted read grant for $uri")
                }
                val pfd = ParcelFileDescriptor.open(toneFile, ParcelFileDescriptor.MODE_READ_ONLY)
                return AssetFileDescriptor(pfd, 0L, AssetFileDescriptor.UNKNOWN_LENGTH)
            }
        }
        provider.attachInfo(app, ProviderInfo().apply { this.authority = authority })
        ShadowContentResolver.registerProviderInternal(authority, provider)
    }

    private fun createHost(
        name: String = "per_acct_notif_${UUID.randomUUID()}",
        toneDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
    ): ViewerHost {
        val sp = app.getSharedPreferences(name, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        return ViewerHost(
            app = app,
            prefs = prefs,
            persistenceIoDispatcher = Dispatchers.Unconfined,
        ).apply {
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

    @Test
    fun reenablingDistinctNotificationGroupAfterDeferredDeletionAndGlobalToneChangeRotatesSurvivingChannel() = runBlocking {
        val host = createHost()
        try {
            val initialGlobalTone = createReadableToneUri("reenable_global_1")
            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, initialGlobalTone)
            host.awaitPendingToneRotations()

            val profile = host.saveAccountProfile(Grid.AGNI, "Maya Linden")!!
            val scope = host.prefs.canonicalAccountScope(profile.gridKey, profile.residentName)
            val rev1ChannelId = BackgroundNotificationChannel.PRIVATE_IM.accountScopedChannelId(scope, 1)
            val rev1Channel = nm.getNotificationChannel(rev1ChannelId)!!
            assertEquals(initialGlobalTone.toUri(), rev1Channel.sound)
            rev1Channel.setBypassDnd(true)
            nm.createNotificationChannel(rev1Channel)

            // Post an active notification referencing rev 1 so retiring the group defers channel deletion.
            val activeNotif = Notification.Builder(app, rev1ChannelId)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Active IM")
                .build()
            nm.notify(9101, activeNotif)

            // Disable distinct group while notification is active -> rev 1 survives on OS.
            host.updateSavedAccountIdentity(
                profile = profile,
                useDistinctNotificationGroup = false,
            )
            host.awaitPendingToneRotations()
            assertNotNull(nm.getNotificationChannel(rev1ChannelId))
            assertTrue(rev1ChannelId in RetiredNotificationChannelCleanupQueue.pendingChannelIds(app))

            // Change global PRIVATE_IM tone while group is disabled.
            val updatedGlobalTone = createReadableToneUri("reenable_global_2")
            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, updatedGlobalTone)
            host.awaitPendingToneRotations()
            assertEquals(
                1,
                host.prefs.accountNotificationChannelRevision(scope, BackgroundNotificationChannel.PRIVATE_IM.channelId),
            )
            assertEquals(initialGlobalTone.toUri(), nm.getNotificationChannel(rev1ChannelId)?.sound)

            // Re-enable distinct group (toneChanged == false): surviving stale channel must rotate to rev 2.
            val disabledProfile = host.savedAccounts.value.first { it.normalizedIdentity() == profile.normalizedIdentity() }
            host.updateSavedAccountIdentity(
                profile = disabledProfile,
                useDistinctNotificationGroup = true,
            )
            host.awaitPendingToneRotations()

            val revAfter = host.prefs.accountNotificationChannelRevision(scope, BackgroundNotificationChannel.PRIVATE_IM.channelId)
            assertEquals(2, revAfter)
            val rev2Channel = nm.getNotificationChannel(
                BackgroundNotificationChannel.PRIVATE_IM.accountScopedChannelId(scope, revAfter),
            )
            assertNotNull(rev2Channel)
            assertEquals(updatedGlobalTone.toUri(), rev2Channel?.sound)
            val expectedLogicalKey = BackgroundNotificationChannel.PRIVATE_IM.accountScopedLogicalKey(scope)
            assertTrue(expectedLogicalKey in host.dndOverrideLostChannelIds.value)
            // Deferred deletion safety preserved: rev 1 still exists while active notification is open.
            assertNotNull(nm.getNotificationChannel(rev1ChannelId))
            assertTrue(rev1ChannelId in RetiredNotificationChannelCleanupQueue.pendingChannelIds(app))

            nm.cancel(9101)
        } finally {
            host.close()
        }
    }

    @Test
    fun settingsBackupImportAndRollbackReconcileAccountGroupsTonesAndSafGrants() = runBlocking {
        registerPersistedGrantToneProvider()
        val host = createHost()
        try {
            val toneOld = "content://app.linkpoint.test.saf/tones/account_old.ogg"
            val toneNew = "content://app.linkpoint.test.saf/tones/account_new.ogg"
            app.contentResolver.takePersistableUriPermission(toneOld.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            app.contentResolver.takePersistableUriPermission(toneNew.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)

            val accountA = host.saveAccountProfile(Grid.AGNI, "Maya Linden")!!
            val accountB = host.saveAccountProfile(Grid.AGNI, "Storebot Resident")!!
            host.updateSavedAccountIdentity(
                profile = accountA,
                notificationToneUri = toneOld,
                useDistinctNotificationGroup = true,
            )
            host.awaitPendingToneRotations()

            val scopeA = host.prefs.canonicalAccountScope(accountA.gridKey, accountA.residentName)
            val scopeB = host.prefs.canonicalAccountScope(accountB.gridKey, accountB.residentName)
            val revABefore = host.prefs.accountNotificationChannelRevision(scopeA, BackgroundNotificationChannel.PRIVATE_IM.channelId)
            assertNotNull(nm.getNotificationChannelGroup(BackgroundNotificationChannel.accountGroupId(scopeA)))
            assertNotNull(nm.getNotificationChannelGroup(BackgroundNotificationChannel.accountGroupId(scopeB)))

            val restoredAccountA = SavedAccountProfile(
                gridKey = Grid.AGNI.key,
                gridLabel = Grid.AGNI.label,
                residentName = "Maya Linden",
                notificationToneUri = toneNew,
                useDistinctNotificationGroup = true,
            )
            val restoredAccountC = SavedAccountProfile(
                gridKey = Grid.AGNI.key,
                gridLabel = Grid.AGNI.label,
                residentName = "Builder Resident",
                useDistinctNotificationGroup = true,
            )
            val scopeC = host.prefs.canonicalAccountScope(restoredAccountC.gridKey, restoredAccountC.residentName)

            val backupDoc = SettingsBackupDocument(
                schemaVersion = 2,
                appVersion = "1.0.0",
                exportedAtUtc = "2027-01-01T00:00:00Z",
                categories = mapOf(
                    SettingsCategory.GRIDS_NAVIGATION to mapOf(
                        "saved_account_profiles" to TypedPrefValue.StringVal(
                            SavedAccountCodec.encode(listOf(restoredAccountA, restoredAccountC)),
                        ),
                    ),
                ),
            )

            // Restore GRIDS_NAVIGATION only (without SOCIAL_AO).
            val importResult = host.importSettingsBackup(
                document = backupDoc,
                selectedCategories = setOf(SettingsCategory.GRIDS_NAVIGATION),
            )
            host.awaitPendingToneRotations()

            assertNull(nm.getNotificationChannelGroup(BackgroundNotificationChannel.accountGroupId(scopeB)))
            assertNotNull(nm.getNotificationChannelGroup(BackgroundNotificationChannel.accountGroupId(scopeC)))
            val revAAfterImport = host.prefs.accountNotificationChannelRevision(scopeA, BackgroundNotificationChannel.PRIVATE_IM.channelId)
            assertEquals(revABefore + 1, revAAfterImport)
            assertEquals(
                toneNew.toUri(),
                nm.getNotificationChannel(BackgroundNotificationChannel.PRIVATE_IM.accountScopedChannelId(scopeA, revAAfterImport))?.sound,
            )
            // Rollback hold must keep toneOld SAF grant alive until Undo is restored or finalized.
            assertTrue(
                app.contentResolver.persistedUriPermissions.any { it.uri == toneOld.toUri() && it.isReadPermission },
            )

            // Roll back the import -> Account B restored, Account C retired, Account A rotated back to toneOld, toneNew released.
            host.restoreSettingsRollback(importResult.rollbackSnapshot)
            host.awaitPendingToneRotations()

            assertNotNull(nm.getNotificationChannelGroup(BackgroundNotificationChannel.accountGroupId(scopeB)))
            assertNull(nm.getNotificationChannelGroup(BackgroundNotificationChannel.accountGroupId(scopeC)))
            val revAAfterRollback = host.prefs.accountNotificationChannelRevision(scopeA, BackgroundNotificationChannel.PRIVATE_IM.channelId)
            assertEquals(revAAfterImport + 1, revAAfterRollback)
            assertEquals(
                toneOld.toUri(),
                nm.getNotificationChannel(BackgroundNotificationChannel.PRIVATE_IM.accountScopedChannelId(scopeA, revAAfterRollback))?.sound,
            )
            assertTrue(
                app.contentResolver.persistedUriPermissions.any { it.uri == toneOld.toUri() && it.isReadPermission },
            )
            assertFalse(
                app.contentResolver.persistedUriPermissions.any { it.uri == toneNew.toUri() && it.isReadPermission },
            )

            // Re-import and finalize rollback -> toneOld SAF grant must be released once unreferenced.
            app.contentResolver.takePersistableUriPermission(toneNew.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val secondImport = host.importSettingsBackup(
                document = backupDoc,
                selectedCategories = setOf(SettingsCategory.GRIDS_NAVIGATION),
            )
            host.awaitPendingToneRotations()
            assertTrue(
                app.contentResolver.persistedUriPermissions.any { it.uri == toneOld.toUri() && it.isReadPermission },
            )
            host.finalizeSettingsRollback(secondImport.rollbackSnapshot)
            assertFalse(
                app.contentResolver.persistedUriPermissions.any { it.uri == toneOld.toUri() && it.isReadPermission },
            )
        } finally {
            host.close()
        }
    }

    @Test
    fun resetGridsNavigationAloneRetiresAllAccountGroupsAndChannels() = runBlocking {
        val host = createHost()
        try {
            val toneUri = "content://app.linkpoint.test.saf/tones/reset_grid_tone.ogg"
            app.contentResolver.takePersistableUriPermission(toneUri.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)

            val accountA = host.saveAccountProfile(Grid.AGNI, "Maya Linden")!!
            val accountB = host.saveAccountProfile(Grid.AGNI, "Storebot Resident")!!
            host.updateSavedAccountIdentity(
                profile = accountA,
                notificationToneUri = toneUri,
                useDistinctNotificationGroup = true,
            )
            host.awaitPendingToneRotations()

            val scopeA = host.prefs.canonicalAccountScope(accountA.gridKey, accountA.residentName)
            val scopeB = host.prefs.canonicalAccountScope(accountB.gridKey, accountB.residentName)
            assertNotNull(nm.getNotificationChannelGroup(BackgroundNotificationChannel.accountGroupId(scopeA)))
            assertNotNull(nm.getNotificationChannelGroup(BackgroundNotificationChannel.accountGroupId(scopeB)))

            // Reset ONLY GRIDS_NAVIGATION without SOCIAL_AO.
            val rollback = host.resetSettingsCategories(setOf(SettingsCategory.GRIDS_NAVIGATION))
            host.awaitPendingToneRotations()

            assertTrue(host.savedAccounts.value.isEmpty())
            assertNull(nm.getNotificationChannelGroup(BackgroundNotificationChannel.accountGroupId(scopeA)))
            assertNull(nm.getNotificationChannelGroup(BackgroundNotificationChannel.accountGroupId(scopeB)))
            for (ch in BackgroundNotificationChannel.ACCOUNT_SCOPED_CHANNELS) {
                assertNull(
                    nm.getNotificationChannel(
                        ch.accountScopedChannelId(
                            scopeA,
                            host.prefs.accountNotificationChannelRevision(scopeA, ch.channelId).coerceAtLeast(1),
                        ),
                    ),
                )
                assertNull(
                    nm.getNotificationChannel(
                        ch.accountScopedChannelId(
                            scopeB,
                            host.prefs.accountNotificationChannelRevision(scopeB, ch.channelId).coerceAtLeast(1),
                        ),
                    ),
                )
            }
            // Rollback hold retains SAF grant until finalized.
            assertTrue(
                app.contentResolver.persistedUriPermissions.any { it.uri == toneUri.toUri() && it.isReadPermission },
            )
            host.finalizeSettingsRollback(rollback)
            assertFalse(
                app.contentResolver.persistedUriPermissions.any { it.uri == toneUri.toUri() && it.isReadPermission },
            )
        } finally {
            host.close()
        }
    }

    @Test
    fun debugSettingWriteResetAndRollbackOfSavedAccountProfilesReconcilesAccountChannels() = runBlocking {
        registerPersistedGrantToneProvider()
        val host = createHost()
        try {
            val tone1 = "content://app.linkpoint.test.saf/tones/debug_tone_1.ogg"
            val tone2 = "content://app.linkpoint.test.saf/tones/debug_tone_2.ogg"
            app.contentResolver.takePersistableUriPermission(tone1.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            app.contentResolver.takePersistableUriPermission(tone2.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)

            val accountA = host.saveAccountProfile(Grid.AGNI, "Maya Linden")!!
            host.updateSavedAccountIdentity(
                profile = accountA,
                notificationToneUri = tone1,
                useDistinctNotificationGroup = true,
            )
            host.awaitPendingToneRotations()

            val scopeA = host.prefs.canonicalAccountScope(accountA.gridKey, accountA.residentName)
            val revBefore = host.prefs.accountNotificationChannelRevision(scopeA, BackgroundNotificationChannel.PRIVATE_IM.channelId)

            val editedA = accountA.copy(notificationToneUri = tone2, useDistinctNotificationGroup = true)
            val addedB = SavedAccountProfile(
                gridKey = Grid.AGNI.key,
                gridLabel = Grid.AGNI.label,
                residentName = "Debug Alt",
                useDistinctNotificationGroup = true,
            )
            val scopeB = host.prefs.canonicalAccountScope(addedB.gridKey, addedB.residentName)

            val writeResult = host.writeDebugSetting(
                key = "saved_account_profiles",
                value = TypedPrefValue.StringVal(SavedAccountCodec.encode(listOf(editedA, addedB))),
            )
            assertTrue(writeResult is DebugSettingWriteResult.Success)
            val writeRollback = (writeResult as DebugSettingWriteResult.Success).rollback
            host.awaitPendingToneRotations()

            val revAfterWrite = host.prefs.accountNotificationChannelRevision(scopeA, BackgroundNotificationChannel.PRIVATE_IM.channelId)
            assertEquals(revBefore + 1, revAfterWrite)
            assertEquals(
                tone2.toUri(),
                nm.getNotificationChannel(BackgroundNotificationChannel.PRIVATE_IM.accountScopedChannelId(scopeA, revAfterWrite))?.sound,
            )
            assertNotNull(nm.getNotificationChannelGroup(BackgroundNotificationChannel.accountGroupId(scopeB)))
            assertTrue(
                app.contentResolver.persistedUriPermissions.any { it.uri == tone1.toUri() && it.isReadPermission },
            )

            // Roll back the debug edit -> Account A returns to tone1, Account B group retired, tone2 released.
            assertTrue(host.restoreDebugSettingRollback(writeRollback))
            host.awaitPendingToneRotations()

            val revAfterRollback = host.prefs.accountNotificationChannelRevision(scopeA, BackgroundNotificationChannel.PRIVATE_IM.channelId)
            assertEquals(revAfterWrite + 1, revAfterRollback)
            assertEquals(
                tone1.toUri(),
                nm.getNotificationChannel(BackgroundNotificationChannel.PRIVATE_IM.accountScopedChannelId(scopeA, revAfterRollback))?.sound,
            )
            assertNull(nm.getNotificationChannelGroup(BackgroundNotificationChannel.accountGroupId(scopeB)))
            assertFalse(
                app.contentResolver.persistedUriPermissions.any { it.uri == tone2.toUri() && it.isReadPermission },
            )

            // Reset saved_account_profiles via Debug Settings -> Account A group retired, tone1 held until finalized.
            val resetResult = host.resetDebugSetting("saved_account_profiles")
            assertTrue(resetResult is DebugSettingResetResult.Success)
            val resetRollback = (resetResult as DebugSettingResetResult.Success).rollback
            host.awaitPendingToneRotations()

            assertNull(nm.getNotificationChannelGroup(BackgroundNotificationChannel.accountGroupId(scopeA)))
            assertTrue(
                app.contentResolver.persistedUriPermissions.any { it.uri == tone1.toUri() && it.isReadPermission },
            )
            host.finalizeDebugSettingRollback(resetRollback)
            assertFalse(
                app.contentResolver.persistedUriPermissions.any { it.uri == tone1.toUri() && it.isReadPermission },
            )
        } finally {
            host.close()
        }
    }

    @Test
    fun deleteCustomGridRetiresRemovedAccountGroupsAndReleasesCustomToneGrants() = runBlocking {
        registerPersistedGrantToneProvider()
        val host = createHost()
        try {
            val customGrid = Grid(
                key = "custom_testgrid",
                label = "Custom Test Grid",
                loginUrl = "https://grid.example.test:8002/",
            )
            val _ = host.prefs.addCustomGrid(customGrid)
            host.customGrids.value = listOf(customGrid)

            val customGridTone = "content://app.linkpoint.test.saf/tones/custom_grid_tone.ogg"
            app.contentResolver.takePersistableUriPermission(customGridTone.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)

            val agniProfile = host.saveAccountProfile(Grid.AGNI, "Maya Linden")!!
            val customProfile = host.saveAccountProfile(customGrid, "Grid Resident")!!
            host.updateSavedAccountIdentity(
                profile = customProfile,
                notificationToneUri = customGridTone,
                useDistinctNotificationGroup = true,
            )
            host.awaitPendingToneRotations()

            val agniScope = host.prefs.canonicalAccountScope(agniProfile.gridKey, agniProfile.residentName)
            val customScope = host.prefs.canonicalAccountScope(customProfile.gridKey, customProfile.residentName)
            assertNotNull(nm.getNotificationChannelGroup(BackgroundNotificationChannel.accountGroupId(agniScope)))
            assertNotNull(nm.getNotificationChannelGroup(BackgroundNotificationChannel.accountGroupId(customScope)))

            host.deleteCustomGrid(customGrid.key)
            host.awaitPendingToneRotations()

            assertNull(nm.getNotificationChannelGroup(BackgroundNotificationChannel.accountGroupId(customScope)))
            for (ch in BackgroundNotificationChannel.ACCOUNT_SCOPED_CHANNELS) {
                assertNull(
                    nm.getNotificationChannel(
                        ch.accountScopedChannelId(
                            customScope,
                            host.prefs.accountNotificationChannelRevision(customScope, ch.channelId).coerceAtLeast(1),
                        ),
                    ),
                )
            }
            assertNotNull(nm.getNotificationChannelGroup(BackgroundNotificationChannel.accountGroupId(agniScope)))
            assertFalse(
                app.contentResolver.persistedUriPermissions.any { it.uri == customGridTone.toUri() && it.isReadPermission },
            )
        } finally {
            host.close()
        }
    }
}
