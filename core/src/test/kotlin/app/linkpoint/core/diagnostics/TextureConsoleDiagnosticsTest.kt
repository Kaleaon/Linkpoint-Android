package app.linkpoint.core.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class TextureConsoleDiagnosticsTest {

    private val fullHeavy = TextureConsoleEntry(
        id = UUID.fromString("a4f9c2e1-0000-0000-0000-000000000001"),
        width = 1024,
        height = 1024,
        targetMaxDimension = 1024,
        streamState = TextureConsoleStreamState.POOLED_FULL,
        priorityTier = TextureConsoleEntry.TIER_SELF_AVATAR,
        distanceMeters = 1.2f,
        isPreviewMip = false,
        residentGpuBytes = 4L * 1024L * 1024L,
    )

    private val previewMid = TextureConsoleEntry(
        id = UUID.fromString("7b12d08a-0000-0000-0000-000000000002"),
        width = 512,
        height = 512,
        targetMaxDimension = 1024,
        streamState = TextureConsoleStreamState.POOLED_PREVIEW,
        priorityTier = TextureConsoleEntry.TIER_WORLD_NEAR,
        distanceMeters = 6.4f,
        isPreviewMip = true,
        residentGpuBytes = 1024L * 1024L,
    )

    private val streamingSmall = TextureConsoleEntry(
        id = UUID.fromString("e93c541f-0000-0000-0000-000000000003"),
        width = 256,
        height = 256,
        targetMaxDimension = 1024,
        streamState = TextureConsoleStreamState.STREAMING,
        priorityTier = TextureConsoleEntry.TIER_WORLD_NEAR,
        distanceMeters = 8.1f,
        isPreviewMip = false,
        residentGpuBytes = 256L * 1024L,
    )

    private val queuedEntry = TextureConsoleEntry(
        id = UUID.fromString("1c88b702-0000-0000-0000-000000000004"),
        width = 0,
        height = 0,
        targetMaxDimension = 2048,
        streamState = TextureConsoleStreamState.QUEUED,
        priorityTier = TextureConsoleEntry.TIER_OTHER_AVATAR_OR_HUD,
        distanceMeters = 4.5f,
        isPreviewMip = false,
        residentGpuBytes = 0L,
    )

    private val failedEntry = TextureConsoleEntry(
        id = UUID.fromString("9f04a311-0000-0000-0000-000000000005"),
        width = 0,
        height = 0,
        targetMaxDimension = 512,
        streamState = TextureConsoleStreamState.FAILED,
        priorityTier = TextureConsoleEntry.TIER_WORLD_DISTANT,
        distanceMeters = 28.0f,
        isPreviewMip = false,
        residentGpuBytes = 0L,
    )

    private val allEntries = listOf(failedEntry, streamingSmall, queuedEntry, previewMid, fullHeavy)

    @Test
    fun sortByVramOrdersLargestResidentBytesFirst() {
        val sorted = filterAndSortTextureConsoleEntries(
            entries = allEntries,
            sortOrder = TextureConsoleSortOrder.VRAM,
        )
        assertEquals(
            listOf(fullHeavy.id, previewMid.id, streamingSmall.id, failedEntry.id, queuedEntry.id),
            sorted.map { it.id },
        )
    }

    @Test
    fun sortByStateOrdersActionableStatesAheadOfFull() {
        val sorted = filterAndSortTextureConsoleEntries(
            entries = allEntries,
            sortOrder = TextureConsoleSortOrder.STATE,
        )
        assertEquals(
            listOf(failedEntry.id, streamingSmall.id, queuedEntry.id, previewMid.id, fullHeavy.id),
            sorted.map { it.id },
        )
    }

    @Test
    fun sortByDimensionOrdersLargestTargetOrCurrentDimensionFirst() {
        val sorted = filterAndSortTextureConsoleEntries(
            entries = allEntries,
            sortOrder = TextureConsoleSortOrder.DIMENSION,
        )
        assertEquals(queuedEntry.id, sorted.first().id)
        assertEquals(failedEntry.id, sorted.last().id)
    }

    @Test
    fun sortByPriorityAndDistanceRespectsTierAndCameraDistance() {
        val byPriority = filterAndSortTextureConsoleEntries(
            entries = allEntries,
            sortOrder = TextureConsoleSortOrder.PRIORITY,
        )
        assertEquals(
            listOf(fullHeavy.id, queuedEntry.id, previewMid.id, streamingSmall.id, failedEntry.id),
            byPriority.map { it.id },
        )

        val byDistance = filterAndSortTextureConsoleEntries(
            entries = allEntries,
            sortOrder = TextureConsoleSortOrder.DISTANCE,
        )
        assertEquals(
            listOf(fullHeavy.id, queuedEntry.id, previewMid.id, streamingSmall.id, failedEntry.id),
            byDistance.map { it.id },
        )
    }

    @Test
    fun stateFiltersMatchExpectedSubsets() {
        val streaming = filterAndSortTextureConsoleEntries(allEntries, filter = TextureConsoleFilter.STREAMING)
        assertEquals(setOf(streamingSmall.id, queuedEntry.id), streaming.map { it.id }.toSet())

        val preview = filterAndSortTextureConsoleEntries(allEntries, filter = TextureConsoleFilter.PREVIEW)
        assertEquals(listOf(previewMid.id), preview.map { it.id })

        val full = filterAndSortTextureConsoleEntries(allEntries, filter = TextureConsoleFilter.FULL)
        assertEquals(listOf(fullHeavy.id), full.map { it.id })

        val failed = filterAndSortTextureConsoleEntries(allEntries, filter = TextureConsoleFilter.FAILED)
        assertEquals(listOf(failedEntry.id), failed.map { it.id })
    }

    @Test
    fun uuidPrefixFilterIsCaseInsensitiveAndHandlesWhitespace() {
        val matched = filterAndSortTextureConsoleEntries(
            entries = allEntries,
            uuidQuery = "  A4F9C ",
        )
        assertEquals(listOf(fullHeavy.id), matched.map { it.id })
        assertEquals("a4f9c2e1", fullHeavy.shortUuid)
        assertTrue(matchesTextureConsoleFilter(fullHeavy, TextureConsoleFilter.ALL))
        assertFalse(matchesTextureConsoleFilter(previewMid, TextureConsoleFilter.FULL))
    }
}
