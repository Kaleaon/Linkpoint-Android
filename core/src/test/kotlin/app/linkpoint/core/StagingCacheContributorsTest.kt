package app.linkpoint.core

import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.DiskSpacePolicy
import app.linkpoint.core.cache.ExternalStorageClearLifecycle
import app.linkpoint.core.cache.ExternalStorageContributor
import app.linkpoint.core.cache.PurgeResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class StagingCacheContributorsTest {

    @Test
    fun `staging contributors are included in overview accounting and reclaimed first in Tier 2a`() {
        val tempRoot = Files.createTempDirectory("staging-cache-test").toFile()
        try {
            var updateBytes = 64L * 1024L
            var sharedBytes = 48L * 1024L
            var uiSoundsBytes = 32L * 1024L
            var preservedBytes = 128L * 1024L
            val reclaimOrder = mutableListOf<String>()

            val manager = AssetCacheManager(
                initialRootDir = tempRoot,
                initialTotalLimitBytes = 256L * 1024L,
                initialPolicy = DiskSpacePolicy(
                    minFreeDiskBytes = 16L * 1024L,
                    autoPurgeEnabled = true,
                ),
                freeSpaceProvider = { 10L * 1024L * 1024L },
                externalStorageContributors = listOf(
                    ExternalStorageContributor(
                        id = AssetCacheManager.CONTRIBUTOR_UPDATE_APKS,
                        purgePriority = -3,
                        bytesUsedProvider = { updateBytes },
                        reclaimer = { bytesToFree ->
                            reclaimOrder += AssetCacheManager.CONTRIBUTOR_UPDATE_APKS
                            val freed = minOf(updateBytes, bytesToFree)
                            updateBytes -= freed
                            PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                        },
                        clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
                    ),
                    ExternalStorageContributor(
                        id = AssetCacheManager.CONTRIBUTOR_SHARED_EXPORTS,
                        purgePriority = -2,
                        bytesUsedProvider = { sharedBytes },
                        reclaimer = { bytesToFree ->
                            reclaimOrder += AssetCacheManager.CONTRIBUTOR_SHARED_EXPORTS
                            val freed = minOf(sharedBytes, bytesToFree)
                            sharedBytes -= freed
                            PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                        },
                        clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
                    ),
                    ExternalStorageContributor(
                        id = AssetCacheManager.CONTRIBUTOR_UI_SOUNDS,
                        purgePriority = -1,
                        bytesUsedProvider = { uiSoundsBytes },
                        reclaimer = { bytesToFree ->
                            reclaimOrder += AssetCacheManager.CONTRIBUTOR_UI_SOUNDS
                            val freed = minOf(uiSoundsBytes, bytesToFree)
                            uiSoundsBytes -= freed
                            PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                        },
                        clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
                    ),
                    ExternalStorageContributor(
                        id = AssetCacheManager.CONTRIBUTOR_BUG_REPORTS,
                        purgePriority = 6,
                        bytesUsedProvider = { preservedBytes },
                        reclaimer = { bytesToFree ->
                            reclaimOrder += AssetCacheManager.CONTRIBUTOR_BUG_REPORTS
                            val freed = minOf(preservedBytes, bytesToFree)
                            preservedBytes -= freed
                            PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                        },
                        clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
                    ),
                ),
            )

            val before = manager.overview()
            assertEquals(64L * 1024L, before.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_UPDATE_APKS])
            assertEquals(48L * 1024L, before.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_SHARED_EXPORTS])
            assertEquals(32L * 1024L, before.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_UI_SOUNDS])
            assertEquals(144L * 1024L, before.sharedReclaimableExternalBytes)
            assertEquals(128L * 1024L, before.sharedPreservedExternalBytes)
            assertEquals(272L * 1024L, before.enforcedGlobalBytesUsed)

            // Bounded reclaimBytes frees staging contributors in priority order and never touches preserved data.
            val result = manager.reclaimBytes(bytesToFree = 200L * 1024L)
            assertEquals(3, result.filesRemoved)
            assertEquals(144L * 1024L, result.bytesFreed)
            assertEquals(
                listOf(
                    AssetCacheManager.CONTRIBUTOR_UPDATE_APKS,
                    AssetCacheManager.CONTRIBUTOR_SHARED_EXPORTS,
                    AssetCacheManager.CONTRIBUTOR_UI_SOUNDS,
                ),
                reclaimOrder,
            )
            assertEquals(0L, updateBytes)
            assertEquals(0L, sharedBytes)
            assertEquals(0L, uiSoundsBytes)
            assertEquals(128L * 1024L, preservedBytes)
            assertFalse(
                "Bounded reclaimBytes must not evict PRESERVED_ON_MANUAL_CLEAR contributors",
                AssetCacheManager.CONTRIBUTOR_BUG_REPORTS in reclaimOrder,
            )

            val after = manager.overview()
            assertTrue(AssetCacheManager.CONTRIBUTOR_UPDATE_APKS !in after.sharedExternalContributorBytes)
            assertTrue(AssetCacheManager.CONTRIBUTOR_SHARED_EXPORTS !in after.sharedExternalContributorBytes)
            assertTrue(AssetCacheManager.CONTRIBUTOR_UI_SOUNDS !in after.sharedExternalContributorBytes)
            assertEquals(128L * 1024L, after.enforcedGlobalBytesUsed)
        } finally {
            val _ = tempRoot.deleteRecursively()
        }
    }
}
