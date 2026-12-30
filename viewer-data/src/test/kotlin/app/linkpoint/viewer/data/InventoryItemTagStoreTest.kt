package app.linkpoint.viewer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID

class InventoryItemTagStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newStore(): InventoryItemTagStore = InventoryItemTagStore(File(tempFolder.root, "item_tags"))

    @Test
    fun tagNormalization_trimsCollapsesCapsLengthDeduplicatesAndCapsCount() {
        assertNull(InventoryItemTagEntry.normalizeTag("   \r\n\t  "))
        assertEquals("cyber punk", InventoryItemTagEntry.normalizeTag("  cyber\n  punk \r "))
        val longTag = "a".repeat(50)
        assertEquals(InventoryItemTagEntry.MAX_TAG_LENGTH, InventoryItemTagEntry.normalizeTag(longTag)!!.length)

        val normalized = InventoryItemTagEntry.normalizeTagList(
            listOf(
                "Formal",
                "formal",
                "  FORMAL  ",
                "cyber",
                "mesh",
                "rp",
                "summer",
                "winter",
                "gift",
                "favorite",
                "overflow-9",
                "overflow-10",
            ),
        )
        assertEquals(InventoryItemTagEntry.MAX_TAGS_PER_ITEM, normalized.size)
        assertEquals(
            listOf("Formal", "cyber", "mesh", "rp", "summer", "winter", "gift", "favorite"),
            normalized,
        )
    }

    @Test
    fun setEntry_persistsTagsAndColorLabelAndRemovesEmptyEntries() {
        val store = newStore()
        val itemId = UUID.randomUUID()

        val saved = store.setEntry(
            accountId = "alice.resident",
            gridScope = "agni",
            targetId = itemId,
            tags = listOf("  Formal ", "formal", "Gala"),
            colorLabel = InventoryColorLabel.PURPLE,
        )
        val entry = saved.entries[itemId]!!
        assertEquals(listOf("Formal", "Gala"), entry.tags)
        assertEquals(InventoryColorLabel.PURPLE, entry.colorLabel)
        assertTrue(entry.hasTag("FORMAL"))
        assertFalse(entry.hasTag("casual"))

        // Reload from disk
        val reloaded = store.load(accountId = "alice.resident", gridScope = "agni")
        assertEquals(saved, reloaded)
        assertEquals(listOf(InventoryColorLabel.PURPLE), reloaded.distinctColorLabels())

        // Clearing tags + colorLabel removes entry completely
        val cleared = store.setEntry(
            accountId = "alice.resident",
            gridScope = "agni",
            targetId = itemId,
            tags = emptyList(),
            colorLabel = null,
        )
        assertTrue(cleared.entries.isEmpty())
    }

    @Test
    fun pruneOrphans_removesDeletedIdsAndLeavesSurvivingEntriesIntact() {
        val store = newStore()
        val deletedItem = UUID.randomUUID()
        val deletedFolder = UUID.randomUUID()
        val survivingItem = UUID.randomUUID()

        val _ = store.setEntry("alice.resident", "agni", deletedItem, listOf("demo"), InventoryColorLabel.RED)
        val _ = store.setEntry("alice.resident", "agni", deletedFolder, listOf("unpack"), null)
        val _ = store.setEntry("alice.resident", "agni", survivingItem, listOf("keep"), InventoryColorLabel.GREEN)

        val afterPrune = store.pruneOrphans(
            accountId = "alice.resident",
            gridScope = "agni",
            deletedIds = listOf(deletedItem, deletedFolder, UUID.randomUUID()),
        )
        assertEquals(setOf(survivingItem), afterPrune.entries.keys)
        assertEquals(listOf("keep"), afterPrune.entries[survivingItem]!!.tags)
        assertEquals(InventoryColorLabel.GREEN, afterPrune.entries[survivingItem]!!.colorLabel)

        // Verify persisted on disk
        val reloaded = store.load("alice.resident", "agni")
        assertEquals(setOf(survivingItem), reloaded.entries.keys)
    }

    @Test
    fun isolation_perAccountAndPerGridAreCompletelySeparate() {
        val store = newStore()
        val sharedItemId = UUID.randomUUID()

        val _ = store.setEntry("alice.resident", "agni", sharedItemId, listOf("agni-tag"), InventoryColorLabel.BLUE)
        val _ = store.setEntry("alice.resident", "aditi", sharedItemId, listOf("aditi-tag"), InventoryColorLabel.ORANGE)
        val _ = store.setEntry("bob.resident", "agni", sharedItemId, listOf("bob-tag"), InventoryColorLabel.GRAY)

        assertEquals(listOf("agni-tag"), store.load("alice.resident", "agni").entries[sharedItemId]!!.tags)
        assertEquals(listOf("aditi-tag"), store.load("alice.resident", "aditi").entries[sharedItemId]!!.tags)
        assertEquals(listOf("bob-tag"), store.load("bob.resident", "agni").entries[sharedItemId]!!.tags)

        store.clearGrid("aditi")
        assertTrue(store.load("alice.resident", "aditi").entries.isEmpty())
        assertEquals(listOf("agni-tag"), store.load("alice.resident", "agni").entries[sharedItemId]!!.tags)
    }

    @Test
    fun byteAccounting_reportsCanonicalPerGridAndFallbackLegacyBytes() {
        val store = newStore()
        assertTrue(store.perGridBytesOnDisk().isEmpty())
        assertEquals(0L, store.sharedLegacyBytesOnDisk())
        assertEquals(0L, store.totalBytesOnDisk())

        val itemId = UUID.randomUUID()
        val _ = store.setEntry("alice.resident", "agni", itemId, listOf("formal"), InventoryColorLabel.BLUE)
        val _ = store.setEntry("alice.resident", "osgrid_org", itemId, listOf("rp"), InventoryColorLabel.PURPLE)
        val _ = store.setEntry("legacy_non_canonical_scope", itemId, listOf("legacy"), InventoryColorLabel.RED)

        val perGrid = store.perGridBytesOnDisk()
        assertEquals(setOf("agni", "osgrid_org"), perGrid.keys)
        assertTrue(perGrid.getValue("agni") > 0L)
        assertTrue(perGrid.getValue("osgrid_org") > 0L)

        val legacyBytes = store.sharedLegacyBytesOnDisk()
        assertTrue("Expected positive legacy/fallback bytes", legacyBytes > 0L)
        assertEquals(perGrid.values.sum() + legacyBytes, store.totalBytesOnDisk())

        store.clearGrid("osgrid_org")
        assertFalse(store.perGridBytesOnDisk().containsKey("osgrid_org"))
        assertTrue(store.perGridBytesOnDisk().containsKey("agni"))
        assertEquals(legacyBytes, store.sharedLegacyBytesOnDisk())
    }

    @Test
    fun matchesGrid_handlesCanonicalAndLegacyScopes() {
        val agniScope = InventoryItemTagStore.composeScope("alice.resident", "agni")
        val aditiScope = InventoryItemTagStore.composeScope("alice.resident", "aditi")

        assertTrue(InventoryItemTagStore.matchesGrid(agniScope, "agni"))
        assertFalse(InventoryItemTagStore.matchesGrid(aditiScope, "agni"))
        assertTrue(InventoryItemTagStore.matchesGrid("agni_alice.resident", "agni"))
        assertTrue(InventoryItemTagStore.matchesGrid("agni:alice.resident", "agni"))
        assertFalse(InventoryItemTagStore.matchesGrid("aditi_alice.resident", "agni"))
        assertFalse(InventoryItemTagStore.matchesGrid("", "agni"))
        assertFalse(InventoryItemTagStore.matchesGrid(agniScope, ""))
    }
}
