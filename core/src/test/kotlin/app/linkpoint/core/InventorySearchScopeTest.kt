package app.linkpoint.core

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventorySearchScope
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.PreparedInventoryQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class InventorySearchScopeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val outfitsFolderId = UUID.fromString("aaaa1111-0000-4000-8000-000000000010")
    private val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000000099")
    private val libraryFolderId = UUID.fromString("bbbb2222-0000-4000-8000-000000000020")

    private val starlightCreatorId = UUID.fromString("cccc3333-0000-4000-8000-000000000001")
    private val otherCreatorId = UUID.fromString("dddd4444-0000-4000-8000-000000000002")

    private val nameMatchItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000001"),
        parentId = outfitsFolderId,
        name = "Starlight Gown",
        assetType = 5,
        invType = 5,
        description = "Evening silk dress",
        assetId = UUID.fromString("20000000-0000-4000-8000-000000000001"),
        creatorId = otherCreatorId,
    )

    private val descMatchItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000002"),
        parentId = outfitsFolderId,
        name = "Gala Notes",
        assetType = 7,
        invType = 7,
        description = "Dress code for starlight gala",
        assetId = UUID.fromString("20000000-0000-4000-8000-000000000002"),
        creatorId = otherCreatorId,
    )

    private val creatorMatchItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000003"),
        parentId = outfitsFolderId,
        name = "Velvet Cloak",
        assetType = 5,
        invType = 5,
        description = "Warm winter wrap",
        assetId = UUID.fromString("20000000-0000-4000-8000-000000000003"),
        creatorId = starlightCreatorId,
    )

    private val uuidMatchItem = InventoryItem(
        id = UUID.fromString("deadbeef-0000-4000-8000-000000000004"),
        parentId = outfitsFolderId,
        name = "Mystery Box",
        assetType = 6,
        invType = 6,
        description = "Unlabeled crate",
        assetId = UUID.fromString("cafebabe-0000-4000-8000-000000000004"),
        creatorId = otherCreatorId,
    )

    private val linkToCreatorMatchItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000005"),
        parentId = outfitsFolderId,
        name = "Outfit Shortcut",
        assetType = 24,
        invType = 5,
        description = "",
        assetId = creatorMatchItem.id,
        creatorId = otherCreatorId,
    )

    private val knownNames = mapOf(
        starlightCreatorId to "Starlight Designs",
        otherCreatorId to "Plain Builder",
    )

    private fun sampleState(): InventoryState = InventoryState(
        rootId = rootId,
        libraryRootId = libraryRootId,
        folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            outfitsFolderId to InventoryFolder(outfitsFolderId, rootId, "Starlight Outfits", -1, 1),
            libraryRootId to InventoryFolder(libraryRootId, null, "Library", -1, 1),
            libraryFolderId to InventoryFolder(libraryFolderId, libraryRootId, "Starlight Samples", -1, 1),
        ),
        items = linkedMapOf(
            outfitsFolderId to listOf(
                nameMatchItem,
                descMatchItem,
                creatorMatchItem,
                uuidMatchItem,
                linkToCreatorMatchItem,
            ),
        ),
        loaded = setOf(rootId, outfitsFolderId, libraryRootId, libraryFolderId),
    )

    @Test
    fun allScopeMatchesNameDescriptionCreatorUuidAndResolvedLinks() {
        val state = sampleState()
        val starlightMatches = state.searchItems(
            query = "starlight",
            knownNames = knownNames,
            scope = InventorySearchScope.ALL,
        )
        assertEquals(
            setOf(nameMatchItem.id, descMatchItem.id, creatorMatchItem.id, linkToCreatorMatchItem.id),
            starlightMatches.map { it.id }.toSet(),
        )

        val uuidMatches = state.searchItems(
            query = "cafebabe",
            knownNames = knownNames,
            scope = InventorySearchScope.ALL,
        )
        assertEquals(listOf(uuidMatchItem.id), uuidMatches.map { it.id })
    }

    @Test
    fun nameScopeMatchesOnlyItemNames() {
        val state = sampleState()
        val matches = state.searchItems(
            query = "STARLIGHT",
            knownNames = knownNames,
            scope = InventorySearchScope.NAME,
        )
        assertEquals(listOf(nameMatchItem.id), matches.map { it.id })
    }

    @Test
    fun descriptionScopeMatchesOnlyItemDescriptions() {
        val state = sampleState()
        val matches = state.searchItems(
            query = "starlight",
            knownNames = knownNames,
            scope = InventorySearchScope.DESCRIPTION,
        )
        assertEquals(listOf(descMatchItem.id), matches.map { it.id })
    }

    @Test
    fun creatorScopeMatchesOnlyCreatorNamesIncludingResolvedLinks() {
        val state = sampleState()
        val matches = state.searchItems(
            query = "starlight",
            knownNames = knownNames,
            scope = InventorySearchScope.CREATOR,
        )
        assertEquals(
            setOf(creatorMatchItem.id, linkToCreatorMatchItem.id),
            matches.map { it.id }.toSet(),
        )
    }

    @Test
    fun uuidScopeUsesZeroAllocationPreparedQueryAndExcludesTextFields() {
        val state = sampleState()
        val itemUuidQuery = PreparedInventoryQuery.from("deadbeef")
        val assetUuidQuery = PreparedInventoryQuery.from("CAFEBABE")
        val creatorUuidQuery = PreparedInventoryQuery.from("cccc3333")

        assertTrue(itemUuidQuery.canMatchUuid)
        assertEquals(
            listOf(uuidMatchItem.id),
            state.searchItems(itemUuidQuery, knownNames = knownNames, scope = InventorySearchScope.UUID).map { it.id },
        )
        assertEquals(
            listOf(uuidMatchItem.id),
            state.searchItems(assetUuidQuery, knownNames = knownNames, scope = InventorySearchScope.UUID).map { it.id },
        )
        assertEquals(
            setOf(creatorMatchItem.id, linkToCreatorMatchItem.id),
            state.searchItems(creatorUuidQuery, knownNames = knownNames, scope = InventorySearchScope.UUID).map { it.id }.toSet(),
        )

        // Hex string in item name must not match under UUID scope unless a UUID actually matches.
        val hexNamedItem = nameMatchItem.copy(
            id = UUID.fromString("11111111-0000-4000-8000-000000000001"),
            name = "deadbeef jacket",
            assetId = UUID.fromString("22222222-0000-4000-8000-000000000001"),
        )
        assertFalse(state.matchesSearchQuery(hexNamedItem, itemUuidQuery, knownNames, scope = InventorySearchScope.UUID))
        assertTrue(state.matchesSearchQuery(hexNamedItem, itemUuidQuery, knownNames, scope = InventorySearchScope.NAME))
    }

    @Test
    fun folderSearchRespectsScopeForPersonalAndLibraryFolders() {
        val state = sampleState()
        assertEquals(
            listOf(outfitsFolderId),
            state.searchFolders("starlight", scope = InventorySearchScope.ALL).map { it.id },
        )
        assertEquals(
            listOf(outfitsFolderId),
            state.searchFolders("starlight", scope = InventorySearchScope.NAME).map { it.id },
        )
        assertTrue(state.searchFolders("starlight", scope = InventorySearchScope.DESCRIPTION).isEmpty())
        assertTrue(state.searchFolders("starlight", scope = InventorySearchScope.CREATOR).isEmpty())
        assertEquals(
            listOf(outfitsFolderId),
            state.searchFolders("aaaa1111", scope = InventorySearchScope.UUID).map { it.id },
        )
        assertEquals(
            listOf(libraryFolderId),
            state.searchLibraryFolders("starlight", scope = InventorySearchScope.NAME).map { it.id },
        )
        assertTrue(state.searchLibraryFolders("starlight", scope = InventorySearchScope.CREATOR).isEmpty())
        assertEquals(
            listOf(libraryFolderId),
            state.searchLibraryFolders("bbbb2222", scope = InventorySearchScope.UUID).map { it.id },
        )
    }
}
