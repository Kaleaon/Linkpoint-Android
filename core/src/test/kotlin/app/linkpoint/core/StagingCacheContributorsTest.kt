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
            var colladaStageBytes = 24L * 1024L
            var videoClipBytes = 40L * 1024L
            var inboundShareBytes = 36L * 1024L
            var bulkSpoolBytes = 28L * 1024L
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
                        id = AssetCacheManager.CONTRIBUTOR_COLLADA_EXPORT_STAGE,
                        purgePriority = -7,
                        bytesUsedProvider = { colladaStageBytes },
                        reclaimer = { bytesToFree ->
                            reclaimOrder += AssetCacheManager.CONTRIBUTOR_COLLADA_EXPORT_STAGE
                            val freed = minOf(colladaStageBytes, bytesToFree)
                            colladaStageBytes -= freed
                            PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                        },
                        clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
                    ),
                    ExternalStorageContributor(
                        id = AssetCacheManager.CONTRIBUTOR_VIDEO_CLIP_TEMP,
                        purgePriority = -6,
                        bytesUsedProvider = { videoClipBytes },
                        reclaimer = { bytesToFree ->
                            reclaimOrder += AssetCacheManager.CONTRIBUTOR_VIDEO_CLIP_TEMP
                            val freed = minOf(videoClipBytes, bytesToFree)
                            videoClipBytes -= freed
                            PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                        },
                        clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
                    ),
                    ExternalStorageContributor(
                        id = AssetCacheManager.CONTRIBUTOR_INBOUND_SHARES,
                        purgePriority = -5,
                        bytesUsedProvider = { inboundShareBytes },
                        reclaimer = { bytesToFree ->
                            reclaimOrder += AssetCacheManager.CONTRIBUTOR_INBOUND_SHARES
                            val freed = minOf(inboundShareBytes, bytesToFree)
                            inboundShareBytes -= freed
                            PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                        },
                        clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
                    ),
                    ExternalStorageContributor(
                        id = AssetCacheManager.CONTRIBUTOR_BULK_UPLOAD_SPOOL,
                        purgePriority = -4,
                        bytesUsedProvider = { bulkSpoolBytes },
                        reclaimer = { bytesToFree ->
                            reclaimOrder += AssetCacheManager.CONTRIBUTOR_BULK_UPLOAD_SPOOL
                            val freed = minOf(bulkSpoolBytes, bytesToFree)
                            bulkSpoolBytes -= freed
                            PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                        },
                        clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
                    ),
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

            val expectedReclaimable = (24L + 40L + 36L + 28L + 64L + 48L + 32L) * 1024L
            val before = manager.overview()
            assertEquals(24L * 1024L, before.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_COLLADA_EXPORT_STAGE])
            assertEquals(40L * 1024L, before.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_VIDEO_CLIP_TEMP])
            assertEquals(36L * 1024L, before.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_INBOUND_SHARES])
            assertEquals(28L * 1024L, before.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_BULK_UPLOAD_SPOOL])
            assertEquals(64L * 1024L, before.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_UPDATE_APKS])
            assertEquals(48L * 1024L, before.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_SHARED_EXPORTS])
            assertEquals(32L * 1024L, before.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_UI_SOUNDS])
            assertEquals(expectedReclaimable, before.sharedReclaimableExternalBytes)
            assertEquals(128L * 1024L, before.sharedPreservedExternalBytes)
            assertEquals(expectedReclaimable + 128L * 1024L, before.enforcedGlobalBytesUsed)

            // Bounded reclaimBytes frees staging contributors in priority order and never touches preserved data.
            val result = manager.reclaimBytes(bytesToFree = 300L * 1024L)
            assertEquals(7, result.filesRemoved)
            assertEquals(expectedReclaimable, result.bytesFreed)
            assertEquals(
                listOf(
                    AssetCacheManager.CONTRIBUTOR_COLLADA_EXPORT_STAGE,
                    AssetCacheManager.CONTRIBUTOR_VIDEO_CLIP_TEMP,
                    AssetCacheManager.CONTRIBUTOR_INBOUND_SHARES,
                    AssetCacheManager.CONTRIBUTOR_BULK_UPLOAD_SPOOL,
                    AssetCacheManager.CONTRIBUTOR_UPDATE_APKS,
                    AssetCacheManager.CONTRIBUTOR_SHARED_EXPORTS,
                    AssetCacheManager.CONTRIBUTOR_UI_SOUNDS,
                ),
                reclaimOrder,
            )
            assertEquals(0L, colladaStageBytes)
            assertEquals(0L, videoClipBytes)
            assertEquals(0L, inboundShareBytes)
            assertEquals(0L, bulkSpoolBytes)
            assertEquals(0L, updateBytes)
            assertEquals(0L, sharedBytes)
            assertEquals(0L, uiSoundsBytes)
            assertEquals(128L * 1024L, preservedBytes)
            assertFalse(
                "Bounded reclaimBytes must not evict PRESERVED_ON_MANUAL_CLEAR contributors",
                AssetCacheManager.CONTRIBUTOR_BUG_REPORTS in reclaimOrder,
            )

            val after = manager.overview()
            assertTrue(AssetCacheManager.CONTRIBUTOR_COLLADA_EXPORT_STAGE !in after.sharedExternalContributorBytes)
            assertTrue(AssetCacheManager.CONTRIBUTOR_VIDEO_CLIP_TEMP !in after.sharedExternalContributorBytes)
            assertTrue(AssetCacheManager.CONTRIBUTOR_INBOUND_SHARES !in after.sharedExternalContributorBytes)
            assertTrue(AssetCacheManager.CONTRIBUTOR_BULK_UPLOAD_SPOOL !in after.sharedExternalContributorBytes)
            assertTrue(AssetCacheManager.CONTRIBUTOR_UPDATE_APKS !in after.sharedExternalContributorBytes)
            assertTrue(AssetCacheManager.CONTRIBUTOR_SHARED_EXPORTS !in after.sharedExternalContributorBytes)
            assertTrue(AssetCacheManager.CONTRIBUTOR_UI_SOUNDS !in after.sharedExternalContributorBytes)
            assertEquals(128L * 1024L, after.enforcedGlobalBytesUsed)
        } finally {
            val _ = tempRoot.deleteRecursively()
        }
    }
}
