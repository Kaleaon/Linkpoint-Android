package app.linkpoint.viewer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class InventorySmartCollectionStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newStore(): InventorySmartCollectionStore = InventorySmartCollectionStore(File(tempFolder.root, "smart_collections"))

    @Test
    fun load_returnsStarterPresetsWhenUnpersisted() {
        val store = newStore()
        val snapshot = store.load(accountId = "alice.resident", gridScope = "agni")
        assertTrue(snapshot.userPresets.isEmpty())
        val all = snapshot.allCollections()
        assertEquals(3, all.size)
        assertTrue(all.all { it.isStarter })
        assertEquals(
            listOf(
                InventorySmartCollectionStore.STARTER_ID_DEMOS_TO_CLEAN,
                InventorySmartCollectionStore.STARTER_ID_UNPACKED_RECENTLY,
                InventorySmartCollectionStore.STARTER_ID_TRANSFERABLE_GIFTS,
            ),
            all.map { it.id },
        )
    }

    @Test
    fun addRenameDelete_roundTripsPresetSerialization() {
        val store = newStore()
        val spec = InventorySmartCollectionFilterSpec(
            tab = "ALL",
            assetFilter = "CLOTHING",
            selectedAssetTypes = listOf(13, 5, 13),
            permissionFilters = listOf("TRANSFERABLE", "COPYABLE", "transferable"),
            includeTrash = false,
            demosOnly = false,
            dateSinceLogoff = false,
            dateDirection = "NEWER_THAN",
            dateHoursAgo = 12,
            dateDaysAgo = 3,
            linkFilter = "HIDE_LINKS",
            emptyFolderVisibility = "HIDE_EMPTY",
            tagFilter = "  Roleplay   Night  ",
            colorLabelFilter = "BLUE",
            sortOrder = "NEWEST_FIRST",
        )

        val added = store.addPreset(
            accountId = "alice.resident",
            gridScope = "agni",
            name = "  Formal   Wardrobe  ",
            filterSpec = spec,
            nowMs = 1_000L,
            id = "preset-formal",
        )
        assertTrue(added is AddSmartCollectionResult.Added)
        val created = (added as AddSmartCollectionResult.Added).preset
        assertEquals("preset-formal", created.id)
        assertEquals("Formal Wardrobe", created.name)
        assertFalse(created.isStarter)
        assertEquals(listOf(5, 13), created.filterSpec.selectedAssetTypes)
        assertEquals(listOf("COPYABLE", "TRANSFERABLE"), created.filterSpec.permissionFilters)
        assertEquals("Roleplay Night", created.filterSpec.tagFilter)
        assertEquals("blue", created.filterSpec.colorLabelFilter)

        // Reload from disk and verify exact round-trip
        val reloaded = store.load(accountId = "alice.resident", gridScope = "agni")
        assertEquals(1, reloaded.userPresets.size)
        assertEquals(created, reloaded.userPresets.single())
        assertEquals(4, reloaded.allCollections().size)

        // Rename user preset
        val renamed = store.renamePreset(
            accountId = "alice.resident",
            gridScope = "agni",
            presetId = "preset-formal",
            newName = "Gala Outfits",
            nowMs = 2_000L,
        )
        assertEquals("Gala Outfits", renamed.userPresets.single().name)
        assertEquals(2_000L, renamed.userPresets.single().updatedAtMs)

        // Starter presets cannot be renamed or deleted
        val afterStarterRename = store.renamePreset(
            accountId = "alice.resident",
            gridScope = "agni",
            presetId = InventorySmartCollectionStore.STARTER_ID_DEMOS_TO_CLEAN,
            newName = "Hacked",
        )
        assertEquals(1, afterStarterRename.userPresets.size)
        val afterStarterDelete = store.deletePreset(
            accountId = "alice.resident",
            gridScope = "agni",
            presetId = InventorySmartCollectionStore.STARTER_ID_DEMOS_TO_CLEAN,
        )
        assertEquals(1, afterStarterDelete.userPresets.size)

        // Delete user preset
        val deleted = store.deletePreset(
            accountId = "alice.resident",
            gridScope = "agni",
            presetId = "preset-formal",
        )
        assertTrue(deleted.userPresets.isEmpty())
        assertEquals(3, deleted.allCollections().size)
    }

    @Test
    fun addPreset_enforces25UserPresetCapAndRejectsBlankName() {
        val store = newStore()
        val blank = store.addPreset(
            accountId = "alice.resident",
            gridScope = "agni",
            name = "   \n\t  ",
            filterSpec = InventorySmartCollectionFilterSpec(demosOnly = true),
        )
        assertEquals(AddSmartCollectionResult.BlankName, blank)

        repeat(InventorySmartCollectionStore.MAX_USER_PRESETS) { idx ->
            val res = store.addPreset(
                accountId = "alice.resident",
                gridScope = "agni",
                name = "Preset $idx",
                filterSpec = InventorySmartCollectionFilterSpec(demosOnly = true),
                id = "preset-$idx",
            )
            assertTrue("Expected preset $idx to succeed", res is AddSmartCollectionResult.Added)
        }

        val overflow = store.addPreset(
            accountId = "alice.resident",
            gridScope = "agni",
            name = "Preset 26",
            filterSpec = InventorySmartCollectionFilterSpec(demosOnly = true),
            id = "preset-overflow",
        )
        assertEquals(AddSmartCollectionResult.CapReached, overflow)
        assertEquals(
            InventorySmartCollectionStore.MAX_USER_PRESETS,
            store.load(accountId = "alice.resident", gridScope = "agni").userPresets.size,
        )
    }

    @Test
    fun isolation_perAccountAndPerGridAreCompletelySeparate() {
        val store = newStore()
        val _ = store.addPreset(
            accountId = "alice.resident",
            gridScope = "agni",
            name = "Agni Alice Preset",
            filterSpec = InventorySmartCollectionFilterSpec(demosOnly = true),
            id = "agni-alice",
        )
        val _ = store.addPreset(
            accountId = "alice.resident",
            gridScope = "aditi",
            name = "Aditi Alice Preset",
            filterSpec = InventorySmartCollectionFilterSpec(includeTrash = true),
            id = "aditi-alice",
        )
        val _ = store.addPreset(
            accountId = "bob.resident",
            gridScope = "agni",
            name = "Agni Bob Preset",
            filterSpec = InventorySmartCollectionFilterSpec(tagFilter = "props"),
            id = "agni-bob",
        )

        assertEquals(listOf("agni-alice"), store.load("alice.resident", "agni").userPresets.map { it.id })
        assertEquals(listOf("aditi-alice"), store.load("alice.resident", "aditi").userPresets.map { it.id })
        assertEquals(listOf("agni-bob"), store.load("bob.resident", "agni").userPresets.map { it.id })

        store.clearGrid("aditi")
        assertTrue(store.load("alice.resident", "aditi").userPresets.isEmpty())
        assertEquals(listOf("agni-alice"), store.load("alice.resident", "agni").userPresets.map { it.id })
    }

    @Test
    fun decode_handlesCorruptJsonGracefully() {
        assertNull(InventorySmartCollectionStore.decode("{not-valid-json"))
        val store = newStore()
        val scope = InventorySmartCollectionStore.composeScope("alice.resident", "agni")
        val target = store.fileForAccount(scope)
        assertNotNull(target)
        target!!.parentFile?.mkdirs()
        target.writeText("{corrupted", Charsets.UTF_8)

        val loaded = store.load(scope)
        assertTrue(loaded.userPresets.isEmpty())
        assertEquals(3, loaded.allCollections().size)
    }

    @Test
    fun byteAccounting_reportsCanonicalPerGridAndFallbackLegacyBytes() {
        val store = newStore()
        assertTrue(store.perGridBytesOnDisk().isEmpty())
        assertEquals(0L, store.sharedLegacyBytesOnDisk())
        assertEquals(0L, store.totalBytesOnDisk())

        val _ = store.addPreset(
            accountId = "alice.resident",
            gridScope = "agni",
            name = "Agni Preset",
            filterSpec = InventorySmartCollectionFilterSpec(demosOnly = true),
            id = "preset-agni",
        )
        val _ = store.addPreset(
            accountId = "alice.resident",
            gridScope = "osgrid_org",
            name = "OSGrid Preset",
            filterSpec = InventorySmartCollectionFilterSpec(includeTrash = true),
            id = "preset-osgrid",
        )
        // Non-canonical fallback scope writes into a flat fallback directory under storageDir.
        val _ = store.addPreset(
            accountScope = "legacy_non_canonical_scope",
            name = "Legacy Preset",
            filterSpec = InventorySmartCollectionFilterSpec(tagFilter = "legacy"),
            id = "preset-legacy",
        )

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
        val agniScope = InventorySmartCollectionStore.composeScope("alice.resident", "agni")
        val aditiScope = InventorySmartCollectionStore.composeScope("alice.resident", "aditi")

        assertTrue(InventorySmartCollectionStore.matchesGrid(agniScope, "agni"))
        assertFalse(InventorySmartCollectionStore.matchesGrid(aditiScope, "agni"))
        assertTrue(InventorySmartCollectionStore.matchesGrid("agni_alice.resident", "agni"))
        assertTrue(InventorySmartCollectionStore.matchesGrid("agni:alice.resident", "agni"))
        assertFalse(InventorySmartCollectionStore.matchesGrid("aditi_alice.resident", "agni"))
        assertFalse(InventorySmartCollectionStore.matchesGrid("", "agni"))
        assertFalse(InventorySmartCollectionStore.matchesGrid(agniScope, ""))
    }
}
