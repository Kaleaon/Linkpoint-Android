package app.linkpoint.viewer.groups

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.AccountGridStorageHelper
import app.linkpoint.viewer.data.GroupNoticeComposerStore
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.ScheduledGroupNotice
import app.linkpoint.viewer.data.ScheduledNoticeStatus
import app.linkpoint.viewer.data.SecretStore
import app.linkpoint.viewer.data.addCustomGrid
import app.linkpoint.viewer.data.loadCustomGrids
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import app.linkpoint.viewer.purgeUnusedGridStorageLocked
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.LooperMode
import java.io.File
import java.util.UUID
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class GroupNoticeComposerLifecycleRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = mutableListOf<ViewerHost>()
    private val cancelledNoticeIds = mutableListOf<String>()
    private val unregisteredHosts = mutableListOf<ViewerHost>()

    @Before
    fun setUp() {
        cancelledNoticeIds.clear()
        unregisteredHosts.clear()
        ScheduledGroupNoticeWorkScheduler.cancelOverrideForTest = { _, noticeId ->
            cancelledNoticeIds += noticeId
        }
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { android.R.string.ok },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.sym_def_app_icon },
            unregisterScheduledGroupNoticeHost = { host -> unregisteredHosts += host },
        )
    }

    @After
    fun tearDown() {
        ScheduledGroupNoticeWorkScheduler.cancelOverrideForTest = null
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun createHost(app: Application, prefsName: String): ViewerHost {
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val secrets = SecretStore(sp, alias = "test_$prefsName") { key }
        val prefs = Prefs(sp = sp, deviceTierDefaults = DeviceTierDefaults.STANDARD, secrets = secrets)
        return ViewerHost(app = app, prefs = prefs).also { createdHosts.add(it) }
    }

    private fun sampleNotice(
        id: String,
        accountScope: String,
        groupId: UUID = UUID.fromString("11111111-1111-1111-1111-111111111111"),
    ) = ScheduledGroupNotice(
        id = id,
        accountScope = accountScope,
        groupId = groupId.toString(),
        groupName = "Builders Guild",
        subject = "Scheduled $id",
        body = "Body for $id",
        scheduledAtMs = 50_000L,
        createdAtMs = 1_000L,
        status = ScheduledNoticeStatus.PENDING,
    )

    @Test
    fun deleteCustomGridCancelsScheduledJobsClearsFilesAndUpdatesCacheOverview() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val composerRoot = File(app.filesDir, GroupNoticeComposerStore.DIRECTORY_NAME)
        val _ = composerRoot.deleteRecursively()

        val host = createHost(app, "composer_delete_grid_${UUID.randomUUID()}")
        val customGrid = Grid(
            key = "composer_custom_grid",
            label = "Composer Custom Grid",
            loginUrl = "https://composer-custom.example.org/login/",
        )
        val _ = host.prefs.addCustomGrid(customGrid)
        host.customGrids.value = host.prefs.loadCustomGrids()
        val customGridCacheKey = GridCacheKey.fromGrid(customGrid)
        val customScope = host.prefs.canonicalAccountScope(customGrid.key, "Alice Custom")
        val agniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Agni")
        val groupId = UUID.fromString("11111111-1111-1111-1111-111111111111")

        val _ = host.groupNoticeComposerStore.saveDraft(customScope, groupId, "Custom Draft", "Body", null, null)
        val _ = host.groupNoticeComposerStore.scheduleNotice(sampleNotice("notice-custom-1", customScope, groupId))
        val _ = host.groupNoticeComposerStore.scheduleNotice(sampleNotice("notice-agni-1", agniScope, groupId))

        // Verify AssetCacheManager overview reports per-grid bytes under CONTRIBUTOR_GROUP_NOTICE_COMPOSER
        // and preserves them on manual cache clear.
        val beforeOverview = host.caches.overview()
        val customGridBefore = beforeOverview.gridEntries.firstOrNull { it.gridKey == customGridCacheKey }
        assertTrue(
            "Expected custom grid bytes to include group_notice_composer",
            (customGridBefore?.bytesUsed ?: 0L) > 0L,
        )
        assertTrue(
            "Expected externalContributorBytes to include CONTRIBUTOR_GROUP_NOTICE_COMPOSER",
            (beforeOverview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_GROUP_NOTICE_COMPOSER] ?: 0L) > 0L,
        )

        host.deleteCustomGrid(customGrid.key)
        host.awaitGridCacheIdle()

        assertTrue(
            "Expected scheduled notice job on deleted grid to be cancelled",
            "notice-custom-1" in cancelledNoticeIds,
        )
        assertFalse(
            "Notice on surviving grid must not be cancelled",
            "notice-agni-1" in cancelledNoticeIds,
        )
        assertNull(host.groupNoticeComposerStore.loadDraft(customScope, groupId))
        assertTrue(host.groupNoticeComposerStore.loadScheduledNotices(customScope).isEmpty())
        assertEquals(
            listOf("notice-agni-1"),
            host.groupNoticeComposerStore.loadScheduledNotices(agniScope).map { it.id },
        )
        assertFalse(
            "Deleted grid directory should be removed from disk",
            File(composerRoot, customGridCacheKey).exists(),
        )
        val afterOverview = host.caches.overview()
        assertEquals(
            0L,
            host.groupNoticeComposerStore.perGridBytesOnDisk()[customGridCacheKey] ?: 0L,
        )
        assertTrue(
            "Surviving grid should still report bytes in cache overview",
            (afterOverview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_GROUP_NOTICE_COMPOSER] ?: 0L) > 0L,
        )
    }

    @Test
    fun purgeUnusedGridStorageLockedCancelsJobsAndClearsGridAndExclusiveScopes() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val composerRoot = File(app.filesDir, GroupNoticeComposerStore.DIRECTORY_NAME)
        val _ = composerRoot.deleteRecursively()

        val host = createHost(app, "composer_purge_grid_${UUID.randomUUID()}")
        val gridKey = "osgrid_purge_test"
        val accountHash = "a".repeat(64)
        val gridScope = "${gridKey}_$accountHash"
        val exclusiveLegacyScope = "legacy-alias-scope"

        val _ = host.groupNoticeComposerStore.scheduleNotice(sampleNotice("notice-grid", gridScope))
        val _ = host.groupNoticeComposerStore.scheduleNotice(sampleNotice("notice-exclusive", exclusiveLegacyScope))

        host.purgeUnusedGridStorageLocked(
            gridCacheKey = gridKey,
            exclusiveScopesToPurge = setOf(exclusiveLegacyScope),
        )

        assertTrue("notice-grid" in cancelledNoticeIds)
        assertTrue("notice-exclusive" in cancelledNoticeIds)
        assertTrue(host.groupNoticeComposerStore.loadScheduledNotices(gridScope).isEmpty())
        assertTrue(host.groupNoticeComposerStore.loadScheduledNotices(exclusiveLegacyScope).isEmpty())
    }

    @Test
    fun removeSavedAccountCancelsJobsAndClearsOnlyRemovedAccountFiles() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val composerRoot = File(app.filesDir, GroupNoticeComposerStore.DIRECTORY_NAME)
        val _ = composerRoot.deleteRecursively()

        val host = createHost(app, "composer_remove_account_${UUID.randomUUID()}")
        val profileA = SavedAccountProfile(gridKey = Grid.AGNI.key, gridLabel = Grid.AGNI.label, residentName = "Alice Resident")
        val profileB = SavedAccountProfile(gridKey = Grid.AGNI.key, gridLabel = Grid.AGNI.label, residentName = "Bob Resident")
        val _ = host.prefs.upsertSavedAccount(profileA)
        val _ = host.prefs.upsertSavedAccount(profileB)

        val scopeA = host.prefs.canonicalAccountScope(profileA.gridKey, profileA.residentName)
        val scopeB = host.prefs.canonicalAccountScope(profileB.gridKey, profileB.residentName)
        val groupId = UUID.fromString("22222222-2222-2222-2222-222222222222")

        val _ = host.groupNoticeComposerStore.saveDraft(scopeA, groupId, "Alice Draft", "Body A", null, null)
        val _ = host.groupNoticeComposerStore.scheduleNotice(sampleNotice("notice-alice", scopeA, groupId))
        val _ = host.groupNoticeComposerStore.scheduleNotice(sampleNotice("notice-bob", scopeB, groupId))

        host.removeSavedAccount(profileA)

        assertTrue("notice-alice" in cancelledNoticeIds)
        assertFalse("notice-bob" in cancelledNoticeIds)
        assertNull(host.groupNoticeComposerStore.loadDraft(scopeA, groupId))
        assertTrue(host.groupNoticeComposerStore.loadScheduledNotices(scopeA).isEmpty())
        assertEquals(
            listOf("notice-bob"),
            host.groupNoticeComposerStore.loadScheduledNotices(scopeB).map { it.id },
        )
        val resolvedA = AccountGridStorageHelper.resolveAccountKey(composerRoot, scopeA)!!
        assertFalse(resolvedA.dir.exists())
    }

    @Test
    fun logoutUnregistersActiveHostThroughViewerHostBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost(app, "composer_logout_${UUID.randomUUID()}")

        host.logout()

        assertEquals(1, unregisteredHosts.size)
        assertSame(host, unregisteredHosts.single())
    }

    @Test
    fun cacheOverviewReportsLegacySharedBytesUnderGroupNoticeComposerContributor() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val composerRoot = File(app.filesDir, GroupNoticeComposerStore.DIRECTORY_NAME)
        val _ = composerRoot.deleteRecursively()

        val host = createHost(app, "composer_legacy_bytes_${UUID.randomUUID()}")
        val _ = host.groupNoticeComposerStore.scheduleNotice(sampleNotice("notice-legacy", "legacy-unscoped-account"))

        val overview = host.caches.overview()
        val expectedLegacyBytes = host.groupNoticeComposerStore.sharedLegacyBytesOnDisk()
        assertTrue(expectedLegacyBytes > 0L)
        assertEquals(
            expectedLegacyBytes,
            overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_GROUP_NOTICE_COMPOSER],
        )
    }
}
