package app.linkpoint.viewer.world.shared

import app.linkpoint.core.diagnostics.TextureConsoleEntry
import app.linkpoint.core.diagnostics.TextureConsoleFilter
import app.linkpoint.core.diagnostics.TextureConsoleSnapshot
import app.linkpoint.core.diagnostics.TextureConsoleSortOrder
import app.linkpoint.core.diagnostics.TextureConsoleStreamState
import app.linkpoint.core.diagnostics.consoleSortRank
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
import kotlin.math.sqrt
import kotlin.random.Random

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

    @Test
    fun buildTextureConsoleSnapshotTieBreakingMatchesUuidToStringAcrossHighBitUuids() {
        val uuids = listOf(
            UUID(0x0000000000000000L, 0x0000000000000001L),
            UUID(0x7fffffffffffffffL, 0x0000000000000000L),
            UUID(0x7fffffffffffffffL, 0x7fffffffffffffffL),
            UUID(0x7fffffffffffffffL, Long.MIN_VALUE),
            UUID(0x7fffffffffffffffL, -1L),
            UUID(Long.MIN_VALUE, 0x0000000000000000L),
            UUID(Long.MIN_VALUE, 0x7fffffffffffffffL),
            UUID(Long.MIN_VALUE, Long.MIN_VALUE),
            UUID(Long.MIN_VALUE, -1L),
            UUID(-1L, 0x0000000000000000L),
            UUID(-1L, -1L),
        )
        // Reverse order to ensure the comparator, not input order, determines the result.
        val resident = linkedMapOf<UUID, ResidentTextureSnapshot>()
        for (id in uuids.reversed()) {
            resident[id] = ResidentTextureSnapshot(
                id = id,
                width = 512,
                height = 512,
                targetMaxDimension = 512,
                isPreviewMip = false,
                residentGpuBytes = 1024L * 1024L,
            )
        }

        val limit = uuids.size - 1
        val snapshot = buildTextureConsoleSnapshot(resident, emptyList(), maxEntries = limit)
        val expectedIds = uuids.sortedBy { it.toString() }.take(limit)

        assertTrue(snapshot.truncated)
        assertEquals(uuids.size, snapshot.totalTrackedCount)
        assertEquals(expectedIds, snapshot.entries.map { it.id })
    }

    @Test
    fun buildTextureConsoleSnapshotBoundedTopKMatchesLegacyFullSortParity() {
        val (resident, tracks) = generateSyntheticDataset(totalCount = 500, seed = 42L)
        val maxEntries = 64

        val actual = buildTextureConsoleSnapshot(resident, tracks, maxEntries = maxEntries)
        val expected = legacyBuildTextureConsoleSnapshot(resident, tracks, maxEntries = maxEntries)

        assertEquals(expected.truncated, actual.truncated)
        assertEquals(expected.totalResidentCount, actual.totalResidentCount)
        assertEquals(expected.totalTrackedCount, actual.totalTrackedCount)
        assertEquals(expected.totalResidentGpuBytes, actual.totalResidentGpuBytes)
        assertEquals(expected.entries, actual.entries)

        // Also verify overlapping resident + track sets where resident.size + tracks.size > limit
        // but unique count <= limit does not report truncated.
        val overlapIds = List(10) { idx -> UUID(idx.toLong(), idx.toLong() + 1L) }
        val overlapResident = overlapIds.associateWith { id ->
            ResidentTextureSnapshot(
                id = id,
                width = 256,
                height = 256,
                targetMaxDimension = 256,
                isPreviewMip = false,
                residentGpuBytes = 256L * 1024L,
            )
        }
        val overlapTracks = overlapIds.map { id ->
            TextureStreamTrackSnapshot(
                id = id,
                priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                distanceSq = 16f,
                targetMaxDimension = 256,
                status = TextureStreamState.POOLED_FULL,
                isPreviewMip = false,
            )
        }
        val overlapSnapshot = buildTextureConsoleSnapshot(overlapResident, overlapTracks, maxEntries = 12)
        assertFalse(overlapSnapshot.truncated)
        assertEquals(10, overlapSnapshot.totalTrackedCount)
        assertEquals(10, overlapSnapshot.entries.size)
        assertEquals(overlapIds.toSet(), overlapSnapshot.entries.map { it.id }.toSet())
    }

    @Test
    fun buildTextureConsoleSnapshotTopKBenchmarkAt2000EntriesAnd256Limit() {
        val (resident, tracks) = generateSyntheticDataset(totalCount = 2000, seed = 1337L)
        val maxEntries = 256

        val legacyResult = legacyBuildTextureConsoleSnapshot(resident, tracks, maxEntries = maxEntries)
        val optimizedResult = buildTextureConsoleSnapshot(resident, tracks, maxEntries = maxEntries)
        assertEquals(legacyResult, optimizedResult)

        // Warm up JIT before measuring before/after timings.
        repeat(15) {
            val _ = legacyBuildTextureConsoleSnapshot(resident, tracks, maxEntries = maxEntries)
            val _ = buildTextureConsoleSnapshot(resident, tracks, maxEntries = maxEntries)
        }

        val iterations = 50
        val legacyStartNs = System.nanoTime()
        var legacyCheck = 0
        repeat(iterations) {
            legacyCheck += legacyBuildTextureConsoleSnapshot(resident, tracks, maxEntries = maxEntries).entries.size
        }
        val legacyElapsedNs = System.nanoTime() - legacyStartNs

        val optimizedStartNs = System.nanoTime()
        var optimizedCheck = 0
        repeat(iterations) {
            optimizedCheck += buildTextureConsoleSnapshot(resident, tracks, maxEntries = maxEntries).entries.size
        }
        val optimizedElapsedNs = System.nanoTime() - optimizedStartNs

        assertEquals(legacyCheck, optimizedCheck)
        val legacyMs = legacyElapsedNs / 1_000_000.0
        val optimizedMs = optimizedElapsedNs / 1_000_000.0
        val speedup = legacyElapsedNs.toDouble() / optimizedElapsedNs.coerceAtLeast(1L).toDouble()
        println(
            "TextureConsoleSnapshot benchmark (T=2000, K=256, $iterations iters): " +
                "legacy=${"%.2f".format(legacyMs)}ms, optimized=${"%.2f".format(optimizedMs)}ms, " +
                "speedup=${"%.2f".format(speedup)}x",
        )
        assertTrue(
            "Expected bounded top-K snapshot (${"%.2f".format(optimizedMs)}ms) to be faster than " +
                "legacy full-sort (${"%.2f".format(legacyMs)}ms)",
            optimizedElapsedNs < legacyElapsedNs,
        )
    }

    private fun generateSyntheticDataset(
        totalCount: Int,
        seed: Long,
    ): Pair<Map<UUID, ResidentTextureSnapshot>, List<TextureStreamTrackSnapshot>> {
        val random = Random(seed)
        val resident = LinkedHashMap<UUID, ResidentTextureSnapshot>(totalCount)
        val tracks = ArrayList<TextureStreamTrackSnapshot>(totalCount)
        val states = TextureStreamState.entries
        val byteBuckets = longArrayOf(
            0L,
            64L * 1024L,
            256L * 1024L,
            1024L * 1024L,
            4L * 1024L * 1024L,
        )

        for (i in 0 until totalCount) {
            val msb = random.nextLong()
            val lsb = random.nextLong()
            val id = UUID(msb, lsb)
            val isResident = i % 5 != 0
            val hasTrack = i % 4 != 0
            val isPreview = i % 7 == 0
            val bytes = byteBuckets[random.nextInt(byteBuckets.size)]

            if (isResident) {
                resident[id] = ResidentTextureSnapshot(
                    id = id,
                    width = if (isPreview) 128 else 512,
                    height = if (isPreview) 128 else 512,
                    targetMaxDimension = 1024,
                    isPreviewMip = isPreview,
                    residentGpuBytes = bytes,
                )
            }
            if (hasTrack || !isResident) {
                tracks.add(
                    TextureStreamTrackSnapshot(
                        id = id,
                        priorityTier = random.nextInt(0, 5),
                        distanceSq = random.nextFloat() * 10_000f,
                        targetMaxDimension = 1024,
                        status = states[random.nextInt(states.size)],
                        isPreviewMip = isPreview,
                    ),
                )
            }
        }
        return resident to tracks
    }

    private fun legacyBuildTextureConsoleSnapshot(
        residentSnapshots: Map<UUID, ResidentTextureSnapshot>,
        streamTracks: List<TextureStreamTrackSnapshot>,
        maxEntries: Int,
    ): TextureConsoleSnapshot {
        val safeLimit = maxEntries.coerceAtLeast(1)
        if (residentSnapshots.isEmpty() && streamTracks.isEmpty()) {
            return TextureConsoleSnapshot.EMPTY
        }
        val tracksById = HashMap<UUID, TextureStreamTrackSnapshot>(streamTracks.size)
        for (track in streamTracks) {
            tracksById[track.id] = track
        }
        val allIds = LinkedHashSet<UUID>(residentSnapshots.size + tracksById.size)
        for (id in residentSnapshots.keys) {
            val _ = allIds.add(id)
        }
        for (id in tracksById.keys) {
            val _ = allIds.add(id)
        }
        var totalResidentGpuBytes = 0L
        val merged = ArrayList<TextureConsoleEntry>(allIds.size)
        for (id in allIds) {
            val resident = residentSnapshots[id]
            val track = tracksById[id]
            val residentBytes = resident?.residentGpuBytes ?: 0L
            totalResidentGpuBytes += residentBytes
            val isPreviewMip = resident?.isPreviewMip ?: (track?.isPreviewMip == true)
            val streamState = when {
                track != null -> {
                    val mapped = track.status.toConsoleStreamState()
                    if (resident != null && !resident.isPreviewMip && mapped == TextureConsoleStreamState.POOLED_PREVIEW) {
                        TextureConsoleStreamState.POOLED_FULL
                    } else {
                        mapped
                    }
                }

                resident?.isPreviewMip == true -> TextureConsoleStreamState.POOLED_PREVIEW

                else -> TextureConsoleStreamState.POOLED_FULL
            }
            val width = resident?.width ?: 0
            val height = resident?.height ?: 0
            val targetMaxDimension = maxOf(
                resident?.targetMaxDimension ?: 0,
                track?.targetMaxDimension ?: 0,
                maxOf(width, height),
            )
            val distanceMeters = track?.distanceSq?.takeIf { it.isFinite() && it >= 0f }?.let { sqrt(it) }
            val priorityTier = track?.priorityTier ?: TextureConsoleEntry.UNKNOWN_PRIORITY_TIER
            val _ = merged.add(
                TextureConsoleEntry(
                    id = id,
                    width = width,
                    height = height,
                    targetMaxDimension = targetMaxDimension,
                    streamState = streamState,
                    priorityTier = priorityTier,
                    distanceMeters = distanceMeters,
                    isPreviewMip = isPreviewMip,
                    residentGpuBytes = residentBytes,
                ),
            )
        }
        val truncated = merged.size > safeLimit
        val bounded = if (truncated) {
            merged
                .sortedWith(
                    compareByDescending<TextureConsoleEntry> { it.residentGpuBytes }
                        .thenBy { it.streamState.consoleSortRank() }
                        .thenBy { it.priorityTier }
                        .thenBy { it.id.toString() },
                )
                .take(safeLimit)
        } else {
            merged
        }
        return TextureConsoleSnapshot(
            entries = bounded,
            totalResidentCount = residentSnapshots.size,
            totalTrackedCount = merged.size,
            totalResidentGpuBytes = totalResidentGpuBytes,
            truncated = truncated,
        )
    }
}
