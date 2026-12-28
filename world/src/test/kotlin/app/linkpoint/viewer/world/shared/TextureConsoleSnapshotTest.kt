package app.linkpoint.viewer.world.shared

import app.linkpoint.core.diagnostics.TextureConsoleEntry
import app.linkpoint.core.diagnostics.TextureConsoleFilter
import app.linkpoint.core.diagnostics.TextureConsoleSortOrder
import app.linkpoint.core.diagnostics.TextureConsoleStreamState
import app.linkpoint.core.diagnostics.filterAndSortTextureConsoleEntries
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class TextureConsoleSnapshotTest {

    private data class FakeGpuTex(
        val width: Int,
        val height: Int,
        val isPreviewMip: Boolean = false,
        val targetMaxDimension: Int = maxOf(width, height),
    )

    private fun fakeBackend(): TextureCacheBackend<FakeGpuTex> = object : TextureCacheBackend<FakeGpuTex> {
        override fun isPreviewMip(texture: FakeGpuTex): Boolean = texture.isPreviewMip
        override fun targetMaxDimension(texture: FakeGpuTex): Int = texture.targetMaxDimension
        override fun supportsFormat(format: TexturePixelFormat): Boolean = true
        override fun estimateBytes(data: TextureData): Long = data.width.toLong() * data.height.toLong() * 4L
        override fun upload(id: UUID, data: TextureData, entry: SharedTextureEntry?): FakeGpuTex = FakeGpuTex(
            width = data.width,
            height = data.height,
            isPreviewMip = data.isPreviewMip,
            targetMaxDimension = data.targetMaxDimension,
        )

        override fun createMediaTexture(width: Int, height: Int, backgroundColorArgb: Int): FakeGpuTex = FakeGpuTex(width, height)
        override fun uploadMediaSubRect(texture: FakeGpuTex, frame: MediaFrame) = Unit
        override fun destroyPromotedPreview(id: UUID, oldTexture: FakeGpuTex, replacement: FakeGpuTex) = Unit
        override fun destroyReplacedMedia(id: UUID, oldTexture: FakeGpuTex, replacement: FakeGpuTex) = Unit
        override fun destroyPrunedMedia(id: UUID, oldTexture: FakeGpuTex) = Unit
        override fun destroyEvictedTexture(id: UUID, oldTexture: FakeGpuTex) = Unit
        override fun destroyOnTeardown(texture: FakeGpuTex) = Unit
    }

    @Test
    fun buildTextureConsoleSnapshotMergesResidentAndStreamerEntriesAndEnforcesBound() {
        val heavyId = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001")
        val previewId = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000002")
        val failedId = UUID.fromString("cccccccc-0000-0000-0000-000000000003")
        val queuedId = UUID.fromString("dddddddd-0000-0000-0000-000000000004")

        val resident = mapOf(
            heavyId to ResidentTextureSnapshot(
                id = heavyId,
                width = 1024,
                height = 1024,
                targetMaxDimension = 1024,
                isPreviewMip = false,
                residentGpuBytes = 4L * 1024L * 1024L,
            ),
            previewId to ResidentTextureSnapshot(
                id = previewId,
                width = 256,
                height = 256,
                targetMaxDimension = 1024,
                isPreviewMip = true,
                residentGpuBytes = 256L * 1024L,
            ),
        )
        val tracks = listOf(
            TextureStreamTrackSnapshot(
                id = heavyId,
                priorityTier = PriorityTextureLoadQueue.TIER_SELF_AVATAR,
                distanceSq = 4f,
                targetMaxDimension = 1024,
                status = TextureStreamState.POOLED_FULL,
                isPreviewMip = false,
            ),
            TextureStreamTrackSnapshot(
                id = previewId,
                priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                distanceSq = 25f,
                targetMaxDimension = 1024,
                status = TextureStreamState.POOLED_PREVIEW,
                isPreviewMip = true,
            ),
            TextureStreamTrackSnapshot(
                id = failedId,
                priorityTier = PriorityTextureLoadQueue.TIER_WORLD_DISTANT,
                distanceSq = 100f,
                targetMaxDimension = 512,
                status = TextureStreamState.FAILED,
                isPreviewMip = false,
            ),
            TextureStreamTrackSnapshot(
                id = queuedId,
                priorityTier = PriorityTextureLoadQueue.TIER_OTHER_AVATAR_OR_HUD,
                distanceSq = 9f,
                targetMaxDimension = 512,
                status = TextureStreamState.QUEUED,
                isPreviewMip = false,
            ),
        )

        val fullSnapshot = buildTextureConsoleSnapshot(resident, tracks, maxEntries = 10)
        assertFalse(fullSnapshot.truncated)
        assertEquals(2, fullSnapshot.totalResidentCount)
        assertEquals(4, fullSnapshot.totalTrackedCount)
        assertEquals(4L * 1024L * 1024L + 256L * 1024L, fullSnapshot.totalResidentGpuBytes)

        val heavyEntry = fullSnapshot.entries.first { it.id == heavyId }
        assertEquals(1024, heavyEntry.width)
        assertEquals(1024, heavyEntry.height)
        assertEquals(TextureConsoleStreamState.POOLED_FULL, heavyEntry.streamState)
        assertEquals(TextureConsoleEntry.TIER_SELF_AVATAR, heavyEntry.priorityTier)
        assertEquals(2.0f, heavyEntry.distanceMeters ?: -1f, 0.01f)
        assertFalse(heavyEntry.isPreviewMip)

        val previewEntry = fullSnapshot.entries.first { it.id == previewId }
        assertTrue(previewEntry.isPreviewMip)
        assertEquals(TextureConsoleStreamState.POOLED_PREVIEW, previewEntry.streamState)
        assertEquals(5.0f, previewEntry.distanceMeters ?: -1f, 0.01f)

        val cappedSnapshot = buildTextureConsoleSnapshot(resident, tracks, maxEntries = 2)
        assertTrue(cappedSnapshot.truncated)
        assertEquals(2, cappedSnapshot.entries.size)
        assertEquals(4, cappedSnapshot.totalTrackedCount)
        assertEquals(listOf(heavyId, previewId), cappedSnapshot.entries.map { it.id })

        val previewOnly = filterAndSortTextureConsoleEntries(
            entries = fullSnapshot.entries,
            filter = TextureConsoleFilter.PREVIEW,
            uuidQuery = "",
            sortOrder = TextureConsoleSortOrder.VRAM,
        )
        assertEquals(listOf(previewId), previewOnly.map { it.id })

        val byPrefix = filterAndSortTextureConsoleEntries(
            entries = fullSnapshot.entries,
            filter = TextureConsoleFilter.ALL,
            uuidQuery = "aaaa",
            sortOrder = TextureConsoleSortOrder.DISTANCE,
        )
        assertEquals(listOf(heavyId), byPrefix.map { it.id })

        val byDimension = filterAndSortTextureConsoleEntries(
            entries = fullSnapshot.entries,
            filter = TextureConsoleFilter.ALL,
            uuidQuery = "",
            sortOrder = TextureConsoleSortOrder.DIMENSION,
        )
        assertEquals(heavyId, byDimension.first().id)
    }

    @Test
    fun coordinatorResidentTextureSnapshotsReflectsInsertAndEviction() {
        val stubHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fetcher = TextureFetcher(stubHttp, scope, { null })
            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = null,
                backend = fakeBackend(),
                maxUploadsPerFrame = 8,
                initialBudgetBytes = 64L * 1024L * 1024L,
            )
            val texId = UUID.fromString("eeeeeeee-0000-0000-0000-000000000005")
            val byteSize = 512L * 512L * 4L

            coordinator.insertResidentAssetForTest(
                id = texId,
                texture = FakeGpuTex(width = 512, height = 512, isPreviewMip = true, targetMaxDimension = 1024),
                byteSize = byteSize,
            )

            val snap = coordinator.residentTextureSnapshots()
            val entry = snap[texId]
            assertNotNull(entry)
            assertEquals(byteSize, entry!!.residentGpuBytes)
            assertEquals(1024, entry.targetMaxDimension)
            assertTrue(entry.isPreviewMip)

            assertTrue(coordinator.evictTexture(texId))
            assertNull(coordinator.residentTextureSnapshots()[texId])

            coordinator.destroy()
        } finally {
            scope.cancel()
        }
    }
}
