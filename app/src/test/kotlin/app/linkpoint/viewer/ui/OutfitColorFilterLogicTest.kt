package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.data.OfflineOutfitEntry
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

class OutfitColorFilterLogicTest {

    @Test
    fun filterSavedOutfitsRanksByPerceptualCieLabDistanceAndExcludesNonMatching() {
        val parentId = UUID.randomUUID()
        val exactEmerald = InventoryFolder(UUID.randomUUID(), parentId, "Emerald Gala", 47, 1)
        val nearEmerald = InventoryFolder(UUID.randomUUID(), parentId, "Mint Evening", 47, 1)
        val crimsonLook = InventoryFolder(UUID.randomUUID(), parentId, "Crimson Velvet", 47, 1)
        val unindexedLook = InventoryFolder(UUID.randomUUID(), parentId, "No Thumbnail Yet", 47, 1)

        val colors = mapOf(
            exactEmerald.id to listOf(0xFF00A572.toInt()),
            nearEmerald.id to listOf(0xFF1BB888.toInt()),
            crimsonLook.id to listOf(0xFF93000A.toInt()),
        )

        val filtered = InventoryActionLogic.filterSavedOutfits(
            folders = listOf(unindexedLook, crimsonLook, nearEmerald, exactEmerald),
            state = InventoryState(),
            query = "",
            dominantColorsByFolderId = colors,
            targetColorArgb = 0xFF00A572.toInt(),
        )

        assertEquals(listOf(exactEmerald.id, nearEmerald.id), filtered.map { it.id })
    }

    @Test
    fun offlineCompanionFilterOutfitsRanksByPerceptualCieLabDistance() {
        val exact = OfflineOutfitEntry(
            folderId = UUID.randomUUID(),
            name = "Cobalt Street",
            itemCount = 6,
            isPinned = false,
            hasThumbnail = true,
            dominantColors = listOf(0xFF4EA8DE.toInt()),
        )
        val near = OfflineOutfitEntry(
            folderId = UUID.randomUUID(),
            name = "Sky Casual",
            itemCount = 4,
            isPinned = true,
            hasThumbnail = true,
            dominantColors = listOf(0xFF66B9E8.toInt()),
        )
        val far = OfflineOutfitEntry(
            folderId = UUID.randomUUID(),
            name = "Gold Formal",
            itemCount = 8,
            isPinned = true,
            hasThumbnail = true,
            dominantColors = listOf(0xFFFFB95F.toInt()),
        )

        val filtered = OfflineCompanionHubLogic.filterOutfits(
            entries = listOf(far, near, exact),
            query = "",
            pinnedOnly = false,
            fallbackTitle = "Outfit",
            targetColorArgb = 0xFF4EA8DE.toInt(),
        )

        assertEquals(listOf(exact.folderId, near.folderId), filtered.map { it.folderId })
    }
}
