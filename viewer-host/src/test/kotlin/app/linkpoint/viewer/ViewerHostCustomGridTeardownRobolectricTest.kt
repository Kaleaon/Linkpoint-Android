package app.linkpoint.viewer

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.RecentInteractionSource
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.data.PersistedGroupSilence
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.SecretStore
import app.linkpoint.viewer.data.accountNotificationChannelRevision
import app.linkpoint.viewer.data.addCustomGrid
import app.linkpoint.viewer.data.loadCustomGrids
import app.linkpoint.viewer.data.loadRecentPeople
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.data.saveGroupChatMuteRules
import app.linkpoint.viewer.data.saveRecentPeople
import app.linkpoint.viewer.data.updateCustomGrid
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
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.LooperMode
import java.util.UUID
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ViewerHostCustomGridTeardownRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = mutableListOf<ViewerHost>()

    @Before
    fun setUp() {
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { android.R.string.ok },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.sym_def_app_icon },
        )
        MediaAudioHostBridge.install(
            resourceProvider = object : MediaAudioResourceProvider {
                override fun stringResId(key: MediaAudioStringKey): Int = android.R.string.ok
                override fun pluralsResId(key: MediaAudioPluralsKey): Int = 0
            },
        )
        clearNotificationChannels()
    }

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
        clearNotificationChannels()
    }

    private fun clearNotificationChannels() {
        val nm = ApplicationProvider.getApplicationContext<Application>()
            .getSystemService(NotificationManager::class.java)
            ?: return
        for (channel in nm.notificationChannels.orEmpty()) {
            nm.deleteNotificationChannel(channel.id)
        }
        for (group in nm.notificationChannelGroups.orEmpty()) {
            nm.deleteNotificationChannelGroup(group.id)
        }
    }

    private fun createHost(app: Application, prefsName: String): ViewerHost {
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val secrets = SecretStore(sp, alias = "test_$prefsName") { key }
        val prefs = Prefs(sp = sp, deviceTierDefaults = DeviceTierDefaults.STANDARD, secrets = secrets)
        return ViewerHost(app = app, prefs = prefs).also { createdHosts.add(it) }
    }

    private fun awaitGridCacheIdleBlocking(host: ViewerHost) {
        runBlocking {
            withTimeout(10_000L) {
                host.awaitGridCacheIdle()
            }
        }
    }

    @Test
    fun deleteCustomGridRetiresNotificationGroupsClearsRecentPeopleAndInvalidatesAlertCaches() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost(app, "teardown_delete_grid_${UUID.randomUUID()}")
        val prefs = host.prefs
        val nm = app.getSystemService(NotificationManager::class.java)

        val customGrid = Grid(
            key = "custom-teardown-grid",
            label = "Teardown Grid",
            loginUrl = "http://teardown.example.org:8002/",
        )
        val gridCacheKey = GridCacheKey.fromGrid(customGrid)
        val _ = prefs.addCustomGrid(customGrid)
        host.customGrids.value = prefs.loadCustomGrids()

        val profile = SavedAccountProfile(
            gridKey = customGrid.key,
            gridLabel = customGrid.label,
            residentName = "Teardown Resident",
            useDistinctNotificationGroup = true,
        )
        val _ = prefs.upsertSavedAccount(profile)
        host.savedAccounts.value = prefs.loadSavedAccounts()
        val accountScope = prefs.canonicalAccountScope(profile.gridKey, profile.residentName)
        val groupId = BackgroundNotificationChannel.accountGroupId(accountScope)

        host.syncAccountNotificationGroupsImpl()
        assertTrue(
            "Expected account notification group before deletion",
            nm.notificationChannelGroups.any { it.id == groupId },
        )

        prefs.saveRecentPeople(
            accountScope,
            listOf(
                RecentPerson(
                    id = UUID.fromString("00000000-0000-0000-0000-000000000301"),
                    name = "Recent Peer",
                    lastSeenAtMs = 1_000L,
                    source = RecentInteractionSource.IM,
                ),
            ),
        )
        val mutedGroupId = UUID.fromString("00000000-0000-0000-0000-000000000302")
        prefs.saveGroupChatMuteRules(
            rules = mapOf(mutedGroupId to PersistedGroupSilence.Indefinite),
            gridScope = gridCacheKey,
        )
        assertTrue(host.companionAlertFilterPolicy.isGroupMutedForGrid(gridCacheKey, mutedGroupId, nowMs = 2_000L))

        host.deleteCustomGrid(customGrid.key)
        awaitGridCacheIdleBlocking(host)

        assertFalse(
            "Deleted custom grid account notification group must be retired",
            nm.notificationChannelGroups.any { it.id == groupId },
        )
        assertTrue(
            "Deleted custom grid account recent_people_v1_ must be cleared",
            prefs.loadRecentPeople(accountScope).isEmpty(),
        )
        assertFalse(
            "Deleted custom grid group mute cache must be evicted from CompanionAlertFilterPolicy",
            host.companionAlertFilterPolicy.isGroupMutedForGrid(gridCacheKey, mutedGroupId, nowMs = 2_000L),
        )
    }

    @Test
    fun deleteAliasCustomGridRetiresExclusiveAliasGroupAndPreservesSharedSurvivingAccount() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost(app, "teardown_alias_grid_${UUID.randomUUID()}")
        val prefs = host.prefs
        val nm = app.getSystemService(NotificationManager::class.java)

        val aliasGrid = Grid(
            key = "custom-agni-alias-teardown",
            label = "Agni Alias",
            loginUrl = Grid.AGNI.loginUrl,
        )
        val _ = prefs.addCustomGrid(aliasGrid)
        host.customGrids.value = prefs.loadCustomGrids()

        val exclusiveAlias = SavedAccountProfile(
            gridKey = aliasGrid.key,
            gridLabel = aliasGrid.label,
            residentName = "Alias Exclusive",
            useDistinctNotificationGroup = true,
        )
        val sharedAlias = SavedAccountProfile(
            gridKey = aliasGrid.key,
            gridLabel = aliasGrid.label,
            residentName = "Shared Survivor",
            useDistinctNotificationGroup = true,
        )
        val sharedCanonical = SavedAccountProfile(
            gridKey = Grid.AGNI.key,
            gridLabel = Grid.AGNI.label,
            residentName = "Shared Survivor",
            useDistinctNotificationGroup = true,
        )
        val _ = prefs.upsertSavedAccount(exclusiveAlias)
        val _ = prefs.upsertSavedAccount(sharedAlias)
        val _ = prefs.upsertSavedAccount(sharedCanonical)
        host.savedAccounts.value = prefs.loadSavedAccounts()

        val exclusiveScope = prefs.canonicalAccountScope(exclusiveAlias.gridKey, exclusiveAlias.residentName)
        val sharedScope = prefs.canonicalAccountScope(sharedCanonical.gridKey, sharedCanonical.residentName)
        val exclusiveGroupId = BackgroundNotificationChannel.accountGroupId(exclusiveScope)
        val sharedGroupId = BackgroundNotificationChannel.accountGroupId(sharedScope)

        host.syncAccountNotificationGroupsImpl()
        assertTrue(nm.notificationChannelGroups.any { it.id == exclusiveGroupId })
        assertTrue(nm.notificationChannelGroups.any { it.id == sharedGroupId })

        val sampleRecent = listOf(
            RecentPerson(
                id = UUID.fromString("00000000-0000-0000-0000-000000000401"),
                name = "Met Avatar",
                lastSeenAtMs = 1_000L,
                source = RecentInteractionSource.IM,
            ),
        )
        prefs.saveRecentPeople(exclusiveScope, sampleRecent)
        prefs.saveRecentPeople(sharedScope, sampleRecent)

        host.deleteCustomGrid(aliasGrid.key)
        awaitGridCacheIdleBlocking(host)

        assertFalse(
            "Exclusive alias account notification group must be retired",
            nm.notificationChannelGroups.any { it.id == exclusiveGroupId },
        )
        assertTrue(
            "Exclusive alias recent_people_v1_ must be cleared",
            prefs.loadRecentPeople(exclusiveScope).isEmpty(),
        )
        assertTrue(
            "Surviving account sharing canonical scope must keep its notification group",
            nm.notificationChannelGroups.any { it.id == sharedGroupId },
        )
        assertEquals(
            "Surviving account sharing canonical scope must keep its recent_people_v1_ pref",
            sampleRecent,
            prefs.loadRecentPeople(sharedScope),
        )
    }

    @Test
    fun customGridUrlMigrationRetiresOldNotificationGroupsSyncsNewGroupsAndInvalidatesAlertCaches() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost(app, "teardown_migrate_grid_${UUID.randomUUID()}")
        val prefs = host.prefs
        val nm = app.getSystemService(NotificationManager::class.java)

        val oldGrid = Grid(
            key = "custom-migrate-grid",
            label = "Migrate Grid",
            loginUrl = "http://migrate-old.example.org:8002/",
        )
        val newGrid = oldGrid.copy(loginUrl = "http://migrate-new.example.org:8002/")
        val oldCacheKey = GridCacheKey.fromGrid(oldGrid)
        val newCacheKey = GridCacheKey.fromGrid(newGrid)
        assertNotEquals(oldCacheKey, newCacheKey)

        val _ = prefs.addCustomGrid(oldGrid)
        host.customGrids.value = prefs.loadCustomGrids()
        val profile = SavedAccountProfile(
            gridKey = oldGrid.key,
            gridLabel = oldGrid.label,
            residentName = "Migrated Resident",
            useDistinctNotificationGroup = true,
        )
        val _ = prefs.upsertSavedAccount(profile)
        host.savedAccounts.value = prefs.loadSavedAccounts()

        val oldAccountScope = prefs.canonicalAccountScope(profile.gridKey, profile.residentName)
        val oldGroupId = BackgroundNotificationChannel.accountGroupId(oldAccountScope)
        host.syncAccountNotificationGroupsImpl()
        assertTrue(
            "Expected oldCacheKey notification group before migration",
            nm.notificationChannelGroups.any { it.id == oldGroupId },
        )

        val mutedGroupId = UUID.fromString("00000000-0000-0000-0000-000000000502")
        prefs.saveGroupChatMuteRules(
            rules = mapOf(mutedGroupId to PersistedGroupSilence.Indefinite),
            gridScope = oldCacheKey,
        )
        assertTrue(host.companionAlertFilterPolicy.isGroupMutedForGrid(oldCacheKey, mutedGroupId, nowMs = 3_000L))

        val updatedList = prefs.updateCustomGrid(oldGrid.key, newGrid)
        val _ = host.finishCustomGridUpdate(oldGrid, newGrid, updatedList)
        awaitGridCacheIdleBlocking(host)

        val newAccountScope = prefs.canonicalAccountScope(profile.gridKey, profile.residentName)
        val newGroupId = BackgroundNotificationChannel.accountGroupId(newAccountScope)
        assertNotEquals(oldGroupId, newGroupId)

        val groupIdsAfterMigration = nm.notificationChannelGroups.map { it.id }.toSet()
        assertFalse(
            "Old GridCacheKey notification group must be retired after URL migration",
            oldGroupId in groupIdsAfterMigration,
        )
        assertTrue(
            "New GridCacheKey notification group must be created after URL migration",
            newGroupId in groupIdsAfterMigration,
        )
        assertFalse(
            "Old GridCacheKey group mute cache must be evicted after URL migration",
            host.companionAlertFilterPolicy.isGroupMutedForGrid(oldCacheKey, mutedGroupId, nowMs = 3_000L),
        )
    }

    @Test
    fun coldStartSyncReconcilesOrphanedAccountGroupsPreservesNonAccountGroupsAndDefersActiveNotifications() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val context: Context = app
        val prefs = Prefs(context)
        val nm = context.getSystemService(NotificationManager::class.java)

        val activeScope = prefs.canonicalAccountScope("agni", "Active Resident")
        val orphanIdleScope = prefs.canonicalAccountScope("custom_deleted_grid", "Orphan Idle")
        val orphanBusyScope = prefs.canonicalAccountScope("custom_busy_grid", "Orphan Busy")

        val activeGroupId = BackgroundNotificationChannel.accountGroupId(activeScope)
        val orphanIdleGroupId = BackgroundNotificationChannel.accountGroupId(orphanIdleScope)
        val orphanBusyGroupId = BackgroundNotificationChannel.accountGroupId(orphanBusyScope)
        val nonAccountGroupId = "custom_non_account_group"

        // Seed OS notification groups and child channels using a first poster (simulating prior app session).
        val priorPoster = AndroidBackgroundNotificationPoster(
            context = context,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
        )
        priorPoster.syncAccountNotificationGroups(
            listOf(
                AccountNotificationGroupSpec(
                    accountScope = activeScope,
                    displayName = "Active Resident",
                    toneUri = null,
                    useDistinctGroup = true,
                ),
                AccountNotificationGroupSpec(
                    accountScope = orphanIdleScope,
                    displayName = "Orphan Idle",
                    toneUri = null,
                    useDistinctGroup = true,
                ),
                AccountNotificationGroupSpec(
                    accountScope = orphanBusyScope,
                    displayName = "Orphan Busy",
                    toneUri = null,
                    useDistinctGroup = true,
                ),
            ),
        )
        nm.createNotificationChannelGroup(NotificationChannelGroup(nonAccountGroupId, "Non-Account Group"))
        val nonAccountChannel = NotificationChannel(
            "non_account_channel",
            "Non-Account Channel",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply { group = nonAccountGroupId }
        nm.createNotificationChannel(nonAccountChannel)

        // Post an active status bar notification on orphanBusyScope so its group/channel must be deferred.
        val busyNotificationId = 9401
        val busyChannelId = BackgroundNotificationChannel.PRIVATE_IM.accountScopedChannelId(
            accountScope = orphanBusyScope,
            revision = prefs.accountNotificationChannelRevision(
                orphanBusyScope,
                BackgroundNotificationChannel.PRIVATE_IM.channelId,
            ),
        )
        val idleChannelId = BackgroundNotificationChannel.PRIVATE_IM.accountScopedChannelId(
            accountScope = orphanIdleScope,
            revision = prefs.accountNotificationChannelRevision(
                orphanIdleScope,
                BackgroundNotificationChannel.PRIVATE_IM.channelId,
            ),
        )
        val busyNotification = android.app.Notification.Builder(context, busyChannelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Busy Sender")
            .setContentText("Still visible")
            .build()
        nm.notify(busyNotificationId, busyNotification)

        // Create a FRESH poster instance (simulating cold app start with empty in-memory activeAccountGroups).
        val freshPoster = AndroidBackgroundNotificationPoster(
            context = context,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
        )
        freshPoster.syncAccountNotificationGroups(
            listOf(
                AccountNotificationGroupSpec(
                    accountScope = activeScope,
                    displayName = "Active Resident",
                    toneUri = null,
                    useDistinctGroup = true,
                ),
            ),
        )

        val groupIdsAfterColdSync = nm.notificationChannelGroups.map { it.id }.toSet()
        assertTrue("Active account group must be preserved", activeGroupId in groupIdsAfterColdSync)
        assertTrue("Non-account group must remain untouched", nonAccountGroupId in groupIdsAfterColdSync)
        assertNotNull("Non-account channel must remain untouched", nm.getNotificationChannel("non_account_channel"))
        assertFalse("Idle orphaned acct_group_ must be deleted on cold-start sync", orphanIdleGroupId in groupIdsAfterColdSync)
        assertNull("Idle orphaned child channel must be deleted on cold-start sync", nm.getNotificationChannel(idleChannelId))
        assertTrue(
            "Orphaned group with active notification must be deferred until dismissed",
            orphanBusyGroupId in groupIdsAfterColdSync,
        )
        assertNotNull(
            "Orphaned channel with active notification must be deferred until dismissed",
            nm.getNotificationChannel(busyChannelId),
        )

        // Dismiss the active notification and re-run cleanup; both channel and group are now reclaimed.
        nm.cancel(busyNotificationId)
        val _ = RetiredNotificationChannelCleanupQueue.drain(context, protectedChannelIds = emptySet(), prefs = prefs)
        val _ = RetiredNotificationChannelCleanupQueue.drainGroups(context, protectedGroupIds = setOf(activeGroupId), prefs = prefs)

        val groupIdsAfterDismiss = nm.notificationChannelGroups.map { it.id }.toSet()
        assertFalse("Deferred orphaned group must be deleted once notification is dismissed", orphanBusyGroupId in groupIdsAfterDismiss)
        assertNull("Deferred orphaned channel must be deleted once notification is dismissed", nm.getNotificationChannel(busyChannelId))
        assertTrue("Active account group must still exist", activeGroupId in groupIdsAfterDismiss)
        assertTrue("Non-account group must still exist", nonAccountGroupId in groupIdsAfterDismiss)
    }
}
