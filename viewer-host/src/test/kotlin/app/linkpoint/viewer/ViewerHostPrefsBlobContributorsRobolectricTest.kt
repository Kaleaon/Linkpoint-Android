package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.scene.AssetBlacklistEntry
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.tools.Contact
import app.linkpoint.viewer.data.FileBackedPrefsBlobStore
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.PrefsBlobNamespace
import app.linkpoint.viewer.data.addCustomGrid
import app.linkpoint.viewer.data.loadAssetBlacklist
import app.linkpoint.viewer.data.loadContacts
import app.linkpoint.viewer.data.saveAssetBlacklist
import app.linkpoint.viewer.data.saveContacts
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ViewerHostPrefsBlobContributorsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var app: Application
    private val createdHosts = mutableListOf<ViewerHost>()

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { android.R.string.ok },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.sym_def_app_icon },
        )
    }

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.logoutJob?.cancel()
            host.close()
        }
        createdHosts.clear()
        ViewerService.isRunning = false
        ViewerService.stopPending = false
    }

    @Test
    fun viewerHostCacheWiringSplitsMuteListAndUserPreferenceBlobsAndReclaimsOnlyMutes() {
        val sp = app.getSharedPreferences("prefs_blob_wiring_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val blobRoot = tempFolder.newFolder("prefs_blobs")
        val blobStore = FileBackedPrefsBlobStore(blobRoot)
        val prefs = Prefs(sp = sp, blobStore = blobStore)

        val inactiveGrid = Grid(
            key = "blob_only_inactive_grid",
            label = "Blob-Only Inactive Grid",
            loginUrl = "https://blob-only.example:8002/",
        )
        val _ = prefs.addCustomGrid(inactiveGrid)
        val inactiveScope = GridCacheKey.fromGrid(inactiveGrid)
        val inactiveAccount = prefs.canonicalAccountScope(inactiveGrid.key, "Inactive User")
        val agentId = UUID.fromString("aaaaaaaa-1111-1111-1111-111111111111")
        val peerId = UUID.fromString("bbbbbbbb-2222-2222-2222-222222222222")

        val muteRaw = "1 $peerId Spammer ${"x".repeat(256)}|0\n"
        prefs.saveCachedMuteList(agentId, muteRaw, MuteListCodec.crc32(muteRaw), inactiveScope)
        prefs.saveContacts(
            listOf(Contact(id = peerId.toString(), name = "Saved Friend", note = "Keep", savedAt = 1L, updatedAt = 2L)),
            inactiveScope,
        )
        prefs.saveAssetBlacklist(
            inactiveAccount,
            listOf(AssetBlacklistEntry(peerId, "Blocked Prim", AssetBlacklistType.OBJECT, "Reg", 1L)),
        )
        assertTrue(blobStore.write(PrefsBlobNamespace.ASSET_BLACKLIST, "legacy_only_acct", """[{"id":"legacy"}]"""))

        val expectedMuteBytes = blobStore.perGridMuteListBytesOnDisk()[inactiveScope] ?: 0L
        val expectedUserBytes = blobStore.perGridUserBlobBytesOnDisk()[inactiveScope] ?: 0L
        val expectedLegacyBytes = blobStore.sharedLegacyUserBlobBytesOnDisk()
        assertTrue(expectedMuteBytes > 0L)
        assertTrue(expectedUserBytes > 0L)
        assertTrue(expectedLegacyBytes > 0L)

        val host = ViewerHost(app = app, prefs = prefs)
        createdHosts += host

        val overview = host.caches.overview()
        assertEquals(
            expectedMuteBytes,
            overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_MUTE_LIST_CACHE],
        )
        assertEquals(
            expectedUserBytes + expectedLegacyBytes,
            overview.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_PREFS_USER_BLOBS],
        )
        assertEquals(
            expectedLegacyBytes,
            overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_PREFS_USER_BLOBS],
        )
        assertNull(overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_MUTE_LIST_CACHE])

        val inactiveEntry = overview.gridEntries.firstOrNull { it.gridKey == inactiveScope }
        assertNotNull("Inactive blob-only grid must appear in CacheOverview.gridEntries", inactiveEntry)
        assertEquals(expectedMuteBytes, inactiveEntry!!.reclaimableBytes)
        assertEquals(expectedUserBytes, inactiveEntry.preservedBytes)
        assertEquals(expectedMuteBytes + expectedUserBytes, inactiveEntry.bytesUsed)

        // Tier 2a reclamation evicts MUTE_LIST while leaving user-authored blobs and legacy_accounts intact.
        val reclaimed = host.caches.reclaimBytes(expectedMuteBytes + expectedUserBytes + expectedLegacyBytes)
        assertTrue(reclaimed.bytesFreed >= expectedMuteBytes)
        assertNull(blobStore.perGridMuteListBytesOnDisk()[inactiveScope])
        assertEquals(expectedUserBytes, blobStore.perGridUserBlobBytesOnDisk()[inactiveScope])
        assertEquals(expectedLegacyBytes, blobStore.sharedLegacyUserBlobBytesOnDisk())
        assertEquals(1, prefs.loadContacts(inactiveScope).size)
        assertEquals(1, prefs.loadAssetBlacklist(inactiveAccount).size)
    }
}
