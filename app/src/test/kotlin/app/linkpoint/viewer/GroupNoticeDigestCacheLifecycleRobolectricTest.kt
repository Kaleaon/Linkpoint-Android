package app.linkpoint.viewer

import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.GroupNoticeSummary
import app.linkpoint.core.model.NoticeAttachmentState
import app.linkpoint.viewer.data.FakeWebViewProfileBackend
import app.linkpoint.viewer.data.GroupNoticeDigestCacheStore
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.addCustomGrid
import app.linkpoint.viewer.data.removeSavedAccount
import app.linkpoint.viewer.data.upsertSavedAccount
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.LooperMode
import java.io.File
import java.net.InetSocketAddress
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class GroupNoticeDigestCacheLifecycleRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun awaitGridCacheIdleBlocking(host: ViewerHost) {
        // awaitGridCacheIdle() only joins host-scope jobs and takes the grid-cache
        // mutex, so awaiting it directly is a suspending gate; no real IO dispatcher.
        runBlocking { withTimeout(10_000L) { host.awaitGridCacheIdle() } }
    }

    private fun awaitCacheOperationIdleBlocking(host: ViewerHost) {
        val _ = runBlocking {
            withTimeout(10_000L) {
                host.cacheOperationState.first { it !is CacheOperationState.Running }
            }
        }
    }

    private fun sampleSummary(groupId: UUID, subject: String): GroupNoticeSummary = GroupNoticeSummary(
        groupId = groupId,
        noticeId = UUID.randomUUID(),
        timestamp = 1_700_000_500L,
        fromName = "Group Officer",
        subject = subject,
        hasAttachment = true,
        assetType = 7,
    )

    @Test
    fun assetCacheManagerOverviewAndReclaimIncludeGroupNoticeDigestBytes() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val store = host.groupNoticeDigestCacheStore
        val _ = store.clearAllGrids()

        val agniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Digest Accounting Agni")
        val aditiScope = host.prefs.canonicalAccountScope(Grid.ADITI.key, "Digest Accounting Aditi")
        val fallbackScope = "LegacyDigestResident@unmapped"
        val groupId = UUID.randomUUID()

        try {
            assertTrue(
                store.saveDigest(
                    accountScope = agniScope,
                    liveNotices = emptyList(),
                    archivedByGroup = mapOf(groupId to listOf(sampleSummary(groupId, "Agni Notice"))),
                    groupNames = mapOf(groupId to "Agni Builders"),
                ),
            )
            // Backdate Agni digest so reclamation deterministically evicts it first.
            val digestRoot = File(app.filesDir, GroupNoticeDigestCacheStore.DIRECTORY_NAME)
            File(digestRoot, GridCacheKey.fromGrid(Grid.AGNI)).walkTopDown()
                .filter { it.isFile }
                .forEach { val _ = it.setLastModified(1_000L) }

            assertTrue(
                store.saveDigest(
                    accountScope = aditiScope,
                    liveNotices = emptyList(),
                    archivedByGroup = mapOf(groupId to listOf(sampleSummary(groupId, "Aditi Notice"))),
                    groupNames = mapOf(groupId to "Aditi Testers"),
                ),
            )
            assertTrue(
                store.saveDigest(
                    accountScope = fallbackScope,
                    liveNotices = emptyList(),
                    archivedByGroup = mapOf(groupId to listOf(sampleSummary(groupId, "Fallback Notice"))),
                    groupNames = mapOf(groupId to "Fallback Group"),
                ),
            )

            val perGrid = store.perGridBytesOnDisk()
            val agniBytes = perGrid[GridCacheKey.fromGrid(Grid.AGNI)] ?: 0L
            val aditiBytes = perGrid[GridCacheKey.fromGrid(Grid.ADITI)] ?: 0L
            val fallbackBytes = store.sharedLegacyBytesOnDisk()
            assertTrue(agniBytes > 0L)
            assertTrue(aditiBytes > 0L)
            assertTrue(fallbackBytes > 0L)

            val overview = host.caches.overview()
            assertEquals(
                agniBytes + aditiBytes + fallbackBytes,
                overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_GROUP_NOTICE_DIGEST],
            )
            assertEquals(
                fallbackBytes,
                overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_GROUP_NOTICE_DIGEST],
            )

            val revBeforeReclaim = store.revision.value
            val reclaimed = host.caches.reclaimBytes(1L)
            assertTrue(reclaimed.filesRemoved > 0)
            assertTrue(reclaimed.bytesFreed > 0L)
            assertTrue(
                "Expected store revision to increment after reclaimBytes",
                store.revision.value > revBeforeReclaim,
            )
            assertNull("Oldest digest directory (Agni) should be evicted first", store.loadDigest(agniScope))
            assertNotNull("Newer digest directory (Aditi) should remain intact", store.loadDigest(aditiScope))
        } finally {
            val _ = store.clearAllGrids()
        }
    }

    @Test
    fun clearingGridOrAccountDuringDebounceWindowDoesNotRecreateDigestFile() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val store = host.groupNoticeDigestCacheStore
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = FakeWebViewProfileBackend(multiProfileSupported = true)

        val profile = SavedAccountProfile(Grid.ADITI.key, Grid.ADITI.label, "Debounce Race Resident")
        val _ = host.prefs.upsertSavedAccount(profile)
        val accountScope = host.prefs.canonicalAccountScope(profile.gridKey, profile.residentName)
        val groupId = UUID.randomUUID()
        val noticeId = UUID.randomUUID()

        try {
            val _ = store.clearAllGrids()
            // Seed read/attachment markers so saveDigest would otherwise write a non-empty digest.json.
            host.seedLoadedGroupNoticeDigestForTest(
                accountScope = accountScope,
                snapshot = null,
                readNoticeIds = setOf(noticeId),
                attachmentStates = mapOf(noticeId to NoticeAttachmentState.ACCEPTED),
            )

            // 1. Account removal during the 500ms debounce window must cancel and block recreation.
            val accountWriteJob = host.persistGroupNoticeDigestAsync(
                accountScope = accountScope,
                lastRefreshedAtMs = 1_700_000_000_000L,
                delayMs = 500L,
            )
            assertNotNull(accountWriteJob)
            host.removeSavedAccount(profile, alsoClearPassword = false)
            runBlocking {
                accountWriteJob!!.join()
                host.lastAccountCleanupJob?.join()
            }
            assertNull("Removed account digest.json must not be recreated", store.loadDigest(accountScope))

            // 2. Grid cache clear during the 500ms debounce window must cancel and block recreation.
            host.seedLoadedGroupNoticeDigestForTest(
                accountScope = accountScope,
                snapshot = null,
                readNoticeIds = setOf(noticeId),
                attachmentStates = mapOf(noticeId to NoticeAttachmentState.DECLINED),
            )
            val gridWriteJob = host.persistGroupNoticeDigestAsync(
                accountScope = accountScope,
                lastRefreshedAtMs = 1_700_000_100_000L,
                delayMs = 500L,
            )
            assertNotNull(gridWriteJob)
            host.clearGridCache(GridCacheKey.fromGrid(Grid.ADITI))
            awaitCacheOperationIdleBlocking(host)
            runBlocking { gridWriteJob!!.join() }
            assertNull("Cleared grid digest.json must not be recreated", store.loadDigest(accountScope))
        } finally {
            val _ = store.clearAllGrids()
            host.webViewStorage.backend = originalBackend
        }
    }

    @Test
    fun loadGroupNoticeDigestForAccountAbortsWhenDisconnectedAndLeavesInMemoryStateEmpty() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val store = host.groupNoticeDigestCacheStore
        val accountScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Disconnected Load Resident")
        val groupId = UUID.randomUUID()
        val summary = sampleSummary(groupId, "Persisted Notice")

        try {
            val _ = store.clearAllGrids()
            assertTrue(
                store.saveDigest(
                    accountScope = accountScope,
                    liveNotices = emptyList(),
                    archivedByGroup = mapOf(groupId to listOf(summary)),
                    groupNames = mapOf(groupId to "Agni Group"),
                    readNoticeIds = setOf(summary.noticeId),
                    attachmentStates = mapOf(summary.noticeId to NoticeAttachmentState.ACCEPTED),
                ),
            )

            // Session is DISCONNECTED in test host; loadGroupNoticeDigestForAccount must abort
            // after IO without populating in-memory digest flows or loadedDigestAccountScope.
            runBlocking {
                host.loadGroupNoticeDigestForAccount(accountScope)
            }

            assertNull(host.loadedDigestAccountScope)
            assertNull(host.cachedGroupNoticeDigest.value)
            assertTrue(host.digestReadNoticeIds.value.isEmpty())
            assertTrue(host.digestAttachmentStates.value.isEmpty())
        } finally {
            val _ = store.clearAllGrids()
        }
    }

    @Test
    fun clearGridCacheAndDeleteCustomGridClearMatchingInMemoryDigestStateOnly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val store = host.groupNoticeDigestCacheStore
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = FakeWebViewProfileBackend(multiProfileSupported = true)

        val aditiGridKey = GridCacheKey.fromGrid(Grid.ADITI)
        val agniGridKey = GridCacheKey.fromGrid(Grid.AGNI)
        val aditiScope = host.prefs.canonicalAccountScope(Grid.ADITI.key, "Inactive Grid Resident")
        val agniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Active Grid Resident")
        val groupId = UUID.randomUUID()
        val aditiNotice = sampleSummary(groupId, "Aditi Notice")
        val agniNotice = sampleSummary(groupId, "Agni Notice")

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/get_grid_info") { exchange ->
            val body = "<gridinfo><gridname>Digest Custom Grid</gridname><login>http://127.0.0.1:${server.address.port}/login</login></gridinfo>"
                .toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()

        try {
            val _ = store.clearAllGrids()
            assertTrue(
                store.saveDigest(
                    accountScope = aditiScope,
                    liveNotices = emptyList(),
                    archivedByGroup = mapOf(groupId to listOf(aditiNotice)),
                    groupNames = mapOf(groupId to "Aditi Group"),
                    readNoticeIds = setOf(aditiNotice.noticeId),
                    attachmentStates = mapOf(aditiNotice.noticeId to NoticeAttachmentState.ACCEPTED),
                ),
            )
            assertTrue(
                store.saveDigest(
                    accountScope = agniScope,
                    liveNotices = emptyList(),
                    archivedByGroup = mapOf(groupId to listOf(agniNotice)),
                    groupNames = mapOf(groupId to "Agni Group"),
                    readNoticeIds = setOf(agniNotice.noticeId),
                    attachmentStates = mapOf(agniNotice.noticeId to NoticeAttachmentState.DECLINED),
                ),
            )

            // Ensure Agni is active so clearing Aditi hits the inactive branch of clearGridCacheLocked.
            host.selectActiveGrid(Grid.AGNI.key)
            awaitGridCacheIdleBlocking(host)

            // 1. Seed in-memory state for Aditi, clear Aditi -> in-memory state must be cleared.
            val aditiSnapshot = store.loadDigest(aditiScope)
            assertNotNull(aditiSnapshot)
            host.seedLoadedGroupNoticeDigestForTest(accountScope = aditiScope, snapshot = aditiSnapshot)
            assertEquals(aditiScope, host.loadedDigestAccountScope)

            host.clearGridCache(aditiGridKey)
            awaitCacheOperationIdleBlocking(host)

            assertNull(host.loadedDigestAccountScope)
            assertNull(host.cachedGroupNoticeDigest.value)
            assertTrue(host.digestReadNoticeIds.value.isEmpty())
            assertTrue(host.digestAttachmentStates.value.isEmpty())
            assertNull(store.loadDigest(aditiScope))
            assertNotNull(store.loadDigest(agniScope))

            // 2. Deleting a custom grid must clear matching in-memory digest state while leaving unrelated grids intact.
            val customGrid = runBlocking {
                withTimeout(10_000L) {
                    host.addCustomGrid(
                        rawUri = "http://127.0.0.1:${server.address.port}/login",
                        customLabel = "Digest Custom Grid",
                        allowCleartextCaps = true,
                    )
                }
            }
            val customScope = host.prefs.canonicalAccountScope(customGrid.key, "Custom Grid Resident")
            val customNotice = sampleSummary(groupId, "Custom Notice")
            assertTrue(
                store.saveDigest(
                    accountScope = customScope,
                    liveNotices = emptyList(),
                    archivedByGroup = mapOf(groupId to listOf(customNotice)),
                    groupNames = mapOf(groupId to "Custom Group"),
                    readNoticeIds = setOf(customNotice.noticeId),
                    attachmentStates = mapOf(customNotice.noticeId to NoticeAttachmentState.ACCEPTED),
                ),
            )
            val customSnapshot = store.loadDigest(customScope)
            assertNotNull(customSnapshot)
            host.seedLoadedGroupNoticeDigestForTest(accountScope = customScope, snapshot = customSnapshot)
            assertEquals(customScope, host.loadedDigestAccountScope)

            host.deleteCustomGrid(customGrid.key)
            awaitGridCacheIdleBlocking(host)

            assertNull(host.loadedDigestAccountScope)
            assertNull(host.cachedGroupNoticeDigest.value)
            assertTrue(host.digestReadNoticeIds.value.isEmpty())
            assertTrue(host.digestAttachmentStates.value.isEmpty())
            assertNull(store.loadDigest(customScope))
            assertNotNull(store.loadDigest(agniScope))
            assertTrue((store.perGridBytesOnDisk()[agniGridKey] ?: 0L) > 0L)
        } finally {
            val _ = store.clearAllGrids()
            server.stop(0)
            host.webViewStorage.backend = originalBackend
        }
    }
}
