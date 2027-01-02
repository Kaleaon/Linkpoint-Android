package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class InventoryActionLogicPart3Test : InventoryActionLogicTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun inventorySearchMatchesUuidsCreatorNamesLinksAndSkipsZeroUuidsAcrossAllFiveTabs() = runBlocking {
        val cofId = UUID.fromString("11111111-1111-4111-8111-111111111146")
        val inboxId = UUID.fromString("11111111-1111-4111-8111-111111111138")
        val libRootId = UUID.fromString("11111111-1111-4111-8111-111111111190")
        val libObjectsId = UUID.fromString("11111111-1111-4111-8111-111111111191")
        val libOwnerId = UUID.fromString("11111111-1111-4111-8111-111111111199")
        val creatorId = UUID.fromString("abcdef12-3456-4789-8abc-def123456789")
        val knownNames = mapOf(creatorId to "Morgan Creator")

        val wornItem = InventoryItem(
            id = UUID.fromString("22222222-1111-4222-8333-444444444441"),
            parentId = customFolderId,
            name = "Cyber Visor",
            assetType = 6,
            invType = 6,
            description = "HUD visor",
            assetId = UUID.fromString("33333333-1111-4222-8333-444444444441"),
            creatorId = creatorId,
            creationDate = 1_765_001_000,
        )
        val wornLink = InventoryItem(
            id = UUID.fromString("22222222-1111-4222-8333-444444444442"),
            parentId = cofId,
            name = "Current Visor Link",
            assetType = 24,
            invType = 6,
            description = "",
            assetId = wornItem.id,
            creatorId = UUID(0L, 0L),
            creationDate = 1_765_001_100,
        )
        val inboxItem = InventoryItem(
            id = UUID.fromString("22222222-1111-4222-8333-444444444443"),
            parentId = inboxId,
            name = "Marketplace Delivery",
            assetType = 6,
            invType = 6,
            description = "Boxed delivery",
            assetId = UUID.fromString("33333333-1111-4222-8333-444444444443"),
            creatorId = creatorId,
            creationDate = 1_765_001_200,
        )
        val libraryItem = InventoryItem(
            id = UUID.fromString("22222222-1111-4222-8333-444444444444"),
            parentId = libObjectsId,
            name = "Starter Lamp",
            assetType = 6,
            invType = 6,
            description = "Library prop",
            assetId = UUID.fromString("33333333-1111-4222-8333-444444444444"),
            creatorId = creatorId,
            ownerId = libOwnerId,
            creationDate = 1_765_001_300,
        )
        val zeroUuidItem = InventoryItem(
            id = UUID.fromString("22222222-1111-4222-8333-444444444445"),
            parentId = customFolderId,
            name = "Blank Prim",
            assetType = 6,
            invType = 6,
            description = "Unassigned ids",
            assetId = UUID(0L, 0L),
            creatorId = UUID(0L, 0L),
            creationDate = 1_765_001_400,
        )

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            libraryOwnerId = libOwnerId,
            folders = listOf(
                InventoryFolder(rootId, null, "My Inventory", 8, 1),
                InventoryFolder(customFolderId, rootId, "Builds", -1, 1),
                InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                InventoryFolder(inboxId, rootId, "Received Items", 50, 1),
                InventoryFolder(libRootId, null, "Library", 8, 1),
                InventoryFolder(libObjectsId, libRootId, "Objects", 6, 1),
            ).associateBy { it.id },
            items = mapOf(
                customFolderId to listOf(wornItem, zeroUuidItem),
                cofId to listOf(wornLink),
                inboxId to listOf(inboxItem),
                libObjectsId to listOf(libraryItem),
            ),
            loaded = setOf(rootId, customFolderId, cofId, inboxId, libRootId, libObjectsId),
        )

        // matchesFilters supports item UUID, asset UUID, creator UUID, cached creator name, AT_LINK target, and skips zero UUIDs
        val defaultFilter = InventoryFilterState(tab = InventoryTab.ALL)
        assertTrue(InventoryActionLogic.matchesFilters(state, wornItem, wornItem.id.toString(), defaultFilter))
        assertTrue(InventoryActionLogic.matchesFilters(state, wornItem, "444444444441", defaultFilter))
        assertTrue(InventoryActionLogic.matchesFilters(state, wornItem, wornItem.assetId.toString(), defaultFilter))
        assertTrue(InventoryActionLogic.matchesFilters(state, wornItem, creatorId.toString(), defaultFilter))
        assertTrue(InventoryActionLogic.matchesFilters(state, wornItem, "morgan", defaultFilter, knownNames))
        assertTrue(InventoryActionLogic.matchesFilters(state, wornLink, wornItem.id.toString(), defaultFilter))
        assertTrue(InventoryActionLogic.matchesFilters(state, wornLink, wornItem.assetId.toString(), defaultFilter))
        assertTrue(InventoryActionLogic.matchesFilters(state, wornLink, "Morgan Creator", defaultFilter, knownNames))
        assertFalse(InventoryActionLogic.matchesFilters(state, zeroUuidItem, "0000", defaultFilter, knownNames))

        // ALL tab: matches target item and AT_LINK by target UUID, asset UUID, creator UUID, and cached creator name
        val allByTargetUuid = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = wornItem.id.toString(),
            filter = InventoryFilterState(tab = InventoryTab.ALL),
            knownNames = knownNames,
        )
        assertEquals(setOf(wornItem.id, wornLink.id), allByTargetUuid.items.map { it.id }.toSet())

        val allByCreatorName = InventoryActionLogic.resolveVisibleEntriesOffMainThread(
            state = state,
            currentFolderId = rootId,
            query = "morgan",
            filter = InventoryFilterState(tab = InventoryTab.ALL),
            knownNames = knownNames,
        )
        assertEquals(setOf(wornItem.id, wornLink.id, inboxItem.id), allByCreatorName.items.map { it.id }.toSet())

        // RECENT tab: matches by partial asset UUID and cached creator name (non-link items)
        val recentByAsset = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "33333333-1111-4222-8333-444444444443",
            filter = InventoryFilterState(tab = InventoryTab.RECENT),
            knownNames = knownNames,
        )
        assertEquals(listOf(inboxItem.id), recentByAsset.items.map { it.id })

        val recentByCreator = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "Morgan Creator",
            filter = InventoryFilterState(tab = InventoryTab.RECENT),
            knownNames = knownNames,
        )
        assertEquals(setOf(wornItem.id, inboxItem.id), recentByCreator.items.map { it.id }.toSet())

        // WORN tab: matches by item UUID, creator UUID, and cached creator name
        val wornByCreator = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "morgan",
            filter = InventoryFilterState(tab = InventoryTab.WORN),
            wornAttachmentIds = setOf(wornItem.id),
            knownNames = knownNames,
        )
        assertEquals(listOf(wornItem.id), wornByCreator.items.map { it.id })

        val wornByAsset = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = wornItem.assetId.toString(),
            filter = InventoryFilterState(tab = InventoryTab.WORN),
            wornAttachmentIds = setOf(wornItem.id),
        )
        assertEquals(listOf(wornItem.id), wornByAsset.items.map { it.id })

        // INBOX tab: matches by item UUID and cached creator name
        val inboxByUuid = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = inboxItem.id.toString(),
            filter = InventoryFilterState(tab = InventoryTab.INBOX),
            knownNames = knownNames,
        )
        assertEquals(listOf(inboxItem.id), inboxByUuid.items.map { it.id })

        val inboxByCreator = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "Morgan",
            filter = InventoryFilterState(tab = InventoryTab.INBOX),
            knownNames = knownNames,
        )
        assertEquals(listOf(inboxItem.id), inboxByCreator.items.map { it.id })

        // LIBRARY tab: matches by asset UUID, creator UUID, and cached creator name
        val libraryByAsset = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = libRootId,
            query = libraryItem.assetId.toString(),
            filter = InventoryFilterState(tab = InventoryTab.LIBRARY),
            knownNames = knownNames,
        )
        assertEquals(listOf(libraryItem.id), libraryByAsset.items.map { it.id })

        val libraryByCreator = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = libRootId,
            query = "Morgan",
            filter = InventoryFilterState(tab = InventoryTab.LIBRARY),
            knownNames = knownNames,
        )
        assertEquals(listOf(libraryItem.id), libraryByCreator.items.map { it.id })

        // Zero-UUID exclusion holds across all tabs
        for (tab in InventoryTab.entries) {
            val zeroResult = InventoryActionLogic.resolveVisibleEntries(
                state = state,
                currentFolderId = if (tab == InventoryTab.LIBRARY) libRootId else rootId,
                query = "0000",
                filter = InventoryFilterState(tab = tab),
                wornAttachmentIds = setOf(wornItem.id),
                knownNames = knownNames,
            )
            assertTrue("Query '0000' must not match zero-UUID items in tab $tab", zeroResult.items.isEmpty())
        }
    }

    @Test
    fun resolveSavedOutfitItemActionsCoversUnwornWornStackableBodyPartAndAttachmentLinks() {
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
        val clothingId = UUID.fromString("00000000-0000-4000-8000-000000000050")
        val bodyPartsId = UUID.fromString("00000000-0000-4000-8000-000000000051")
        val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000052")
        val outfitId = UUID.fromString("00000000-0000-4000-8000-000000000053")

        val jacketTarget = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000001"),
            parentId = clothingId,
            name = "Leather Jacket",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            description = "",
            flags = WearableType.JACKET.code,
            assetId = UUID.fromString("40000000-0000-4000-8000-000000000001"),
        )
        val jacketLink = InventoryItem(
            id = UUID.fromString("31000000-0000-4000-8000-000000000001"),
            parentId = outfitId,
            name = "Leather Jacket (link)",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 18,
            description = "",
            flags = WearableType.JACKET.code,
            assetId = jacketTarget.id,
        )

        val shapeTarget = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000002"),
            parentId = bodyPartsId,
            name = "Tall Shape",
            assetType = InventoryActionLogic.ASSET_BODY_PART,
            invType = 18,
            description = "",
            flags = WearableType.SHAPE.code,
            assetId = UUID.fromString("40000000-0000-4000-8000-000000000002"),
        )
        val shapeLink = InventoryItem(
            id = UUID.fromString("31000000-0000-4000-8000-000000000002"),
            parentId = outfitId,
            name = "Tall Shape",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 18,
            description = "",
            flags = WearableType.SHAPE.code,
            assetId = shapeTarget.id,
        )

        val physicsTarget = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000003"),
            parentId = clothingId,
            name = "Soft Physics",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            description = "",
            flags = WearableType.PHYSICS.code,
            assetId = UUID.fromString("40000000-0000-4000-8000-000000000003"),
        )
        val physicsLink = InventoryItem(
            id = UUID.fromString("31000000-0000-4000-8000-000000000003"),
            parentId = outfitId,
            name = "Soft Physics",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 18,
            description = "",
            flags = WearableType.PHYSICS.code,
            assetId = physicsTarget.id,
        )

        val glassesTarget = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000004"),
            parentId = objectsId,
            name = "Aviator Shades",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "",
            assetId = UUID.fromString("40000000-0000-4000-8000-000000000004"),
        )
        val glassesLink = InventoryItem(
            id = UUID.fromString("31000000-0000-4000-8000-000000000004"),
            parentId = outfitId,
            name = "Aviator Shades",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 6,
            description = "",
            assetId = glassesTarget.id,
        )

        val cofGlassesLink = InventoryItem(
            id = UUID.fromString("32000000-0000-4000-8000-000000000004"),
            parentId = cofId,
            name = "Aviator Shades",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 6,
            description = "",
            assetId = glassesTarget.id,
        )

        val notecardLink = InventoryItem(
            id = UUID.fromString("31000000-0000-4000-8000-000000000005"),
            parentId = outfitId,
            name = "Credits Note",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 7,
            description = "",
            assetId = notecardItem.id,
        )

        val folders = listOf(
            InventoryFolder(rootId, null, "My Inventory", 8, 1),
            InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
            InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
            InventoryFolder(bodyPartsId, rootId, "Body Parts", 13, 1),
            InventoryFolder(objectsId, rootId, "Objects", 6, 1),
            InventoryFolder(outfitId, rootId, "Streetwear", -1, 1),
        ).associateBy { it.id }

        val state = InventoryState(
            rootId = rootId,
            folders = folders,
            items = mapOf(
                clothingId to listOf(jacketTarget, physicsTarget),
                bodyPartsId to listOf(shapeTarget),
                objectsId to listOf(glassesTarget),
                nestedCustomId to listOf(notecardItem),
                outfitId to listOf(jacketLink, shapeLink, physicsLink, glassesLink, notecardLink),
            ),
            loaded = setOf(rootId, cofId, clothingId, bodyPartsId, objectsId, outfitId),
        )

        // 1. Unworn stackable clothing link -> primary ADD, both Add and Wear (Replace) available.
        val unwornJacket = InventoryActionLogic.resolveSavedOutfitItemActions(
            state = state,
            item = jacketLink,
            wornWearables = emptyMap(),
            wornAttachmentIds = emptySet(),
        )
        assertEquals("Leather Jacket", unwornJacket.resolvedName)
        assertEquals("Jacket", unwornJacket.typeLabel)
        assertFalse(unwornJacket.isWorn)
        assertTrue(unwornJacket.isWearable)
        assertFalse(unwornJacket.isAttachment)
        assertTrue(unwornJacket.supportsLayering)
        assertEquals(SavedOutfitItemPrimaryAction.ADD, unwornJacket.primaryAction)
        assertTrue(unwornJacket.canAdd)
        assertTrue(unwornJacket.canWearReplace)
        assertFalse(unwornJacket.canTakeOffOrDetach)
        assertTrue(unwornJacket.canRemoveFromOutfit)
        assertFalse(unwornJacket.canEditWearable)
        assertNull(unwornJacket.wornWearable)

        // 2. Worn stackable clothing link -> primary TAKE_OFF, layering overflow options remain available.
        val wornJacket = InventoryActionLogic.resolveSavedOutfitItemActions(
            state = state,
            item = jacketLink,
            wornWearables = mapOf(
                WearableType.JACKET to listOf(
                    WornWearable(
                        wearableType = WearableType.JACKET,
                        itemId = jacketTarget.id,
                        assetId = jacketTarget.assetId!!,
                        name = jacketTarget.name,
                    ),
                ),
            ),
            wornAttachmentIds = emptySet(),
        )
        assertTrue(wornJacket.isWorn)
        assertEquals(SavedOutfitItemPrimaryAction.TAKE_OFF, wornJacket.primaryAction)
        assertTrue(wornJacket.canTakeOffOrDetach)
        assertTrue(wornJacket.canAdd)
        assertTrue(wornJacket.canWearReplace)
        assertTrue(wornJacket.canEditWearable)
        assertEquals(WearableType.JACKET, wornJacket.wornWearable?.wearableType)
        assertEquals(jacketTarget.id, wornJacket.wornWearable?.itemId)

        // 3. Unworn mandatory body part -> primary WEAR (single-layer), no Add, cannot Take Off.
        val unwornShape = InventoryActionLogic.resolveSavedOutfitItemActions(
            state = state,
            item = shapeLink,
            wornWearables = emptyMap(),
            wornAttachmentIds = emptySet(),
        )
        assertFalse(unwornShape.isWorn)
        assertTrue(unwornShape.isMandatoryBodyPart)
        assertFalse(unwornShape.supportsLayering)
        assertEquals(SavedOutfitItemPrimaryAction.WEAR, unwornShape.primaryAction)
        assertFalse(unwornShape.canAdd)
        assertTrue(unwornShape.canWearReplace)
        assertFalse(unwornShape.canTakeOffOrDetach)
        assertFalse(unwornShape.canEditWearable)
        assertNull(unwornShape.wornWearable)

        // 4. Worn mandatory body parts (SHAPE, SKIN, HAIR, EYES) -> Take Off disabled, Remove from outfit allowed.
        for (mandatoryType in listOf(WearableType.SHAPE, WearableType.SKIN, WearableType.HAIR, WearableType.EYES)) {
            val target = InventoryItem(
                id = UUID.randomUUID(),
                parentId = bodyPartsId,
                name = "Base ${mandatoryType.label}",
                assetType = InventoryActionLogic.ASSET_BODY_PART,
                invType = 18,
                description = "",
                flags = mandatoryType.code,
                assetId = UUID.randomUUID(),
            )
            val link = InventoryItem(
                id = UUID.randomUUID(),
                parentId = outfitId,
                name = target.name,
                assetType = InventoryActionLogic.ASSET_LINK,
                invType = 18,
                description = "",
                flags = mandatoryType.code,
                assetId = target.id,
            )
            val bpState = state.copy(
                items = state.items + (bodyPartsId to listOf(target)) + (outfitId to listOf(link)),
            )
            val wornMandatory = InventoryActionLogic.resolveSavedOutfitItemActions(
                state = bpState,
                item = link,
                wornWearables = mapOf(
                    mandatoryType to listOf(
                        WornWearable(
                            wearableType = mandatoryType,
                            itemId = target.id,
                            assetId = target.assetId!!,
                            name = target.name,
                        ),
                    ),
                ),
                wornAttachmentIds = emptySet(),
            )
            assertTrue("${mandatoryType.label} should be worn", wornMandatory.isWorn)
            assertTrue("${mandatoryType.label} should be mandatory", wornMandatory.isMandatoryBodyPart)
            assertEquals(SavedOutfitItemPrimaryAction.TAKE_OFF, wornMandatory.primaryAction)
            assertFalse("${mandatoryType.label} must not allow Take Off", wornMandatory.canTakeOffOrDetach)
            assertFalse(wornMandatory.canAdd)
            assertFalse(wornMandatory.canWearReplace)
            assertTrue(wornMandatory.canRemoveFromOutfit)
            assertTrue("${mandatoryType.label} should allow Edit", wornMandatory.canEditWearable)
            assertEquals(mandatoryType, wornMandatory.wornWearable?.wearableType)
            assertEquals(target.id, wornMandatory.wornWearable?.itemId)
        }

        // 5. Worn Physics (non-mandatory, single-layer) -> Take Off enabled, no layering.
        val wornPhysics = InventoryActionLogic.resolveSavedOutfitItemActions(
            state = state,
            item = physicsLink,
            wornWearables = mapOf(
                WearableType.PHYSICS to listOf(
                    WornWearable(
                        wearableType = WearableType.PHYSICS,
                        itemId = physicsTarget.id,
                        assetId = physicsTarget.assetId!!,
                        name = physicsTarget.name,
                    ),
                ),
            ),
            wornAttachmentIds = emptySet(),
        )
        assertTrue(wornPhysics.isWorn)
        assertFalse(wornPhysics.isMandatoryBodyPart)
        assertFalse(wornPhysics.supportsLayering)
        assertEquals(SavedOutfitItemPrimaryAction.TAKE_OFF, wornPhysics.primaryAction)
        assertTrue(wornPhysics.canTakeOffOrDetach)
        assertFalse(wornPhysics.canAdd)
        assertFalse(wornPhysics.canWearReplace)
        assertTrue(wornPhysics.canEditWearable)
        assertEquals(WearableType.PHYSICS, wornPhysics.wornWearable?.wearableType)
        assertEquals(physicsTarget.id, wornPhysics.wornWearable?.itemId)

        // 6. Unworn attachment link -> primary ADD, supports layering (Add + Wear/Replace).
        val unwornGlasses = InventoryActionLogic.resolveSavedOutfitItemActions(
            state = state,
            item = glassesLink,
            wornWearables = emptyMap(),
            wornAttachmentIds = emptySet(),
        )
        assertFalse(unwornGlasses.isWorn)
        assertTrue(unwornGlasses.isAttachment)
        assertTrue(unwornGlasses.supportsLayering)
        assertEquals(SavedOutfitItemPrimaryAction.ADD, unwornGlasses.primaryAction)
        assertTrue(unwornGlasses.canAdd)
        assertTrue(unwornGlasses.canWearReplace)
        assertFalse(unwornGlasses.canTakeOffOrDetach)
        assertFalse(unwornGlasses.canEditWearable)
        assertNull(unwornGlasses.wornWearable)

        // 7. Worn attachment link via wornAttachmentIds -> primary DETACH.
        val wornGlassesById = InventoryActionLogic.resolveSavedOutfitItemActions(
            state = state,
            item = glassesLink,
            wornWearables = emptyMap(),
            wornAttachmentIds = setOf(glassesTarget.id),
        )
        assertTrue(wornGlassesById.isWorn)
        assertEquals(SavedOutfitItemPrimaryAction.DETACH, wornGlassesById.primaryAction)
        assertTrue(wornGlassesById.canTakeOffOrDetach)
        assertTrue(wornGlassesById.canAdd)
        assertTrue(wornGlassesById.canWearReplace)
        assertFalse(wornGlassesById.canEditWearable)
        assertNull(wornGlassesById.wornWearable)

        // 8. Worn attachment link via COF link -> primary DETACH.
        val stateWithCofAttachment = state.copy(items = state.items + (cofId to listOf(cofGlassesLink)))
        val wornGlassesByCof = InventoryActionLogic.resolveSavedOutfitItemActions(
            state = stateWithCofAttachment,
            item = glassesLink,
            wornWearables = emptyMap(),
            wornAttachmentIds = emptySet(),
        )
        assertTrue(wornGlassesByCof.isWorn)
        assertEquals(SavedOutfitItemPrimaryAction.DETACH, wornGlassesByCof.primaryAction)

        // 9. Unsupported item (Notecard link) -> primary NONE, only Remove from outfit available.
        val unsupported = InventoryActionLogic.resolveSavedOutfitItemActions(
            state = state,
            item = notecardLink,
            wornWearables = emptyMap(),
            wornAttachmentIds = emptySet(),
        )
        assertFalse(unsupported.isWorn)
        assertFalse(unsupported.isWearable)
        assertFalse(unsupported.isAttachment)
        assertEquals(SavedOutfitItemPrimaryAction.NONE, unsupported.primaryAction)
        assertFalse(unsupported.canAdd)
        assertFalse(unsupported.canWearReplace)
        assertFalse(unsupported.canTakeOffOrDetach)
        assertTrue(unsupported.canRemoveFromOutfit)
        assertTrue(unsupported.hasOverflowActions)
        assertFalse(unsupported.canEditWearable)
        assertNull(unsupported.wornWearable)

        // 10. Non-link original wearable placed directly inside an outfit folder -> wearable actions allowed,
        // but canRemoveFromOutfit MUST be false so the original asset cannot be permanently deleted.
        val originalJacketInOutfit = jacketTarget.copy(parentId = outfitId)
        val originalWearableActions = InventoryActionLogic.resolveSavedOutfitItemActions(
            state = state,
            item = originalJacketInOutfit,
            wornWearables = emptyMap(),
            wornAttachmentIds = emptySet(),
        )
        assertTrue(originalWearableActions.isWearable)
        assertEquals(SavedOutfitItemPrimaryAction.ADD, originalWearableActions.primaryAction)
        assertTrue(originalWearableActions.canAdd)
        assertTrue(originalWearableActions.canWearReplace)
        assertFalse(originalWearableActions.canRemoveFromOutfit)
        assertTrue(originalWearableActions.hasOverflowActions)

        // 11. Non-link original non-wearable (e.g. Notecard) placed inside an outfit folder ->
        // no primary action, canRemoveFromOutfit is false, and hasOverflowActions is false.
        val originalNotecardInOutfit = notecardItem.copy(parentId = outfitId)
        val originalNonWearableActions = InventoryActionLogic.resolveSavedOutfitItemActions(
            state = state,
            item = originalNotecardInOutfit,
            wornWearables = emptyMap(),
            wornAttachmentIds = emptySet(),
        )
        assertFalse(originalNonWearableActions.isWearable)
        assertFalse(originalNonWearableActions.isAttachment)
        assertEquals(SavedOutfitItemPrimaryAction.NONE, originalNonWearableActions.primaryAction)
        assertFalse(originalNonWearableActions.canAdd)
        assertFalse(originalNonWearableActions.canWearReplace)
        assertFalse(originalNonWearableActions.canTakeOffOrDetach)
        assertFalse(originalNonWearableActions.canRemoveFromOutfit)
        assertFalse(originalNonWearableActions.hasOverflowActions)
    }

    @Test
    fun capabilitiesForEnablesFindOriginalOnItemAndFolderLinksIncludingCofTrashAndLibrary() {
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
        val libRootId = UUID.fromString("00000000-0000-4000-8000-000000000100")
        val libOwnerId = UUID.fromString("11111111-1111-0000-0000-000100bba000")
        val base = sampleState()

        val cofLink = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000001"),
            parentId = cofId,
            name = "Worn Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 0,
            description = "",
            assetId = notecardItem.id,
        )
        val trashFolderLink = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000002"),
            parentId = trashedSubfolderId,
            name = "Trashed Folder Link",
            assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
            invType = 0,
            description = "",
            assetId = nestedCustomId,
        )
        val libraryLink = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000003"),
            parentId = libRootId,
            name = "Library Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 0,
            description = "",
            assetId = landmarkItem.id,
            ownerId = libOwnerId,
        )

        val state = base.copy(
            libraryRootId = libRootId,
            libraryOwnerId = libOwnerId,
            folders = base.folders + mapOf(
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                libRootId to InventoryFolder(libRootId, null, "Library", 8, 1),
            ),
            items = base.items + mapOf(
                cofId to listOf(cofLink),
                trashedSubfolderId to listOf(trashedItem, trashFolderLink),
                libRootId to listOf(libraryLink),
            ),
            loaded = base.loaded + setOf(cofId, libRootId),
        )

        // Regular items and folders do NOT expose Find Original.
        assertFalse(InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(notecardItem)).canFindOriginal)
        assertFalse(InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(requireNotNull(state.folders[nestedCustomId]))).canFindOriginal)

        // AT_LINK in Current Outfit enables Find Original while preserving SL protocol rules blocking share/copy/relink.
        val cofCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(cofLink))
        assertTrue(cofCaps.canFindOriginal)
        assertFalse(cofCaps.canShare)
        assertFalse(cofCaps.canCopy)
        assertFalse(cofCaps.canCreateLink)

        // AT_LINK_FOLDER in Trash enables Find Original while still blocking share/copy/relink.
        val trashCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(trashFolderLink))
        assertTrue(trashCaps.canFindOriginal)
        assertFalse(trashCaps.canShare)
        assertFalse(trashCaps.canCopy)
        assertFalse(trashCaps.canCreateLink)

        // Library link enables Find Original.
        val libCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(libraryLink))
        assertTrue(libCaps.canFindOriginal)
        assertFalse(libCaps.canShare)
        assertFalse(libCaps.canCopy)
        assertFalse(libCaps.canCreateLink)

        // Protocol share validation error for links outside Current Outfit/Trash remains unchanged.
        val regularLink = cofLink.copy(id = UUID.fromString("30000000-0000-4000-8000-000000000004"), parentId = customFolderId)
        assertEquals(
            InventoryShareBlockedReason.LINK_ITEM,
            InventoryActionLogic.shareValidationError(state, InventoryTarget.Item(regularLink)),
        )
    }

    @Test
    fun resolveFindOriginalHandlesChainedLinksFolderLinksLibraryUnloadedAndBrokenTargets() {
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
        val libRootId = UUID.fromString("00000000-0000-4000-8000-000000000100")
        val libSubId = UUID.fromString("00000000-0000-4000-8000-000000000105")
        val libOwnerId = UUID.fromString("11111111-1111-0000-8000-000100bba000")
        val base = sampleState()

        val libItem = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000001"),
            parentId = libSubId,
            name = "Starter Jacket",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 5,
            description = "",
            assetId = null,
            ownerId = libOwnerId,
        )
        val hop2Link = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000002"),
            parentId = customFolderId,
            name = "Link Hop 2",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 0,
            description = "",
            assetId = notecardItem.id,
        )
        val hop1Link = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000003"),
            parentId = cofId,
            name = "Link Hop 1",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 0,
            description = "",
            assetId = hop2Link.id,
        )
        val libItemLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000004"),
            parentId = cofId,
            name = "Starter Jacket Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 0,
            description = "",
            assetId = libItem.id,
        )
        val nestedFolderLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000005"),
            parentId = cofId,
            name = "Skyboxes Shortcut",
            assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
            invType = 0,
            description = "",
            assetId = nestedCustomId,
        )
        val rootChildFolderLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000006"),
            parentId = cofId,
            name = "Textures Shortcut",
            assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
            invType = 0,
            description = "",
            assetId = texturesId,
        )
        val libFolderLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000007"),
            parentId = cofId,
            name = "Library Outfits Shortcut",
            assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
            invType = 0,
            description = "",
            assetId = libSubId,
        )
        val missingTargetId = UUID.fromString("40000000-0000-4000-8000-000000000099")
        val danglingLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000008"),
            parentId = cofId,
            name = "Missing Item Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 0,
            description = "",
            assetId = missingTargetId,
        )
        val cycleAId = UUID.fromString("40000000-0000-4000-8000-00000000000a")
        val cycleBId = UUID.fromString("40000000-0000-4000-8000-00000000000b")
        val cycleA = InventoryItem(
            id = cycleAId,
            parentId = cofId,
            name = "Cycle A",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 0,
            description = "",
            assetId = cycleBId,
        )
        val cycleB = InventoryItem(
            id = cycleBId,
            parentId = cofId,
            name = "Cycle B",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 0,
            description = "",
            assetId = cycleAId,
        )
        val brokenFolderLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000009"),
            parentId = cofId,
            name = "Purged Folder Link",
            assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
            invType = 0,
            description = "",
            assetId = UUID.fromString("99999999-0000-4000-8000-000000000099"),
        )

        val partialState = base.copy(
            libraryRootId = libRootId,
            libraryOwnerId = libOwnerId,
            folders = base.folders + mapOf(
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                libRootId to InventoryFolder(libRootId, null, "Library", 8, 1),
                libSubId to InventoryFolder(libSubId, libRootId, "Starter Outfits", 5, 1),
            ),
            items = base.items + mapOf(
                customFolderId to listOf(hop2Link),
                cofId to listOf(hop1Link, libItemLink, nestedFolderLink, rootChildFolderLink, libFolderLink, danglingLink, cycleA, cycleB, brokenFolderLink),
                libSubId to listOf(libItem),
            ),
            loaded = base.loaded + setOf(cofId, customFolderId, libRootId, libSubId),
        )
        val fullyLoadedState = partialState.copy(loaded = partialState.folders.keys)

        // Chained AT_LINK -> AT_LINK -> real item resolves to the final original item and parent path.
        assertEquals(
            FindOriginalResolution.Resolved(
                targetId = notecardItem.id,
                isFolder = false,
                isLibrary = false,
                navigationPath = listOf(customFolderId, nestedCustomId),
            ),
            InventoryActionLogic.resolveFindOriginal(partialState, hop1Link),
        )

        // Link to a Library item flags isLibrary = true and computes Library path.
        assertEquals(
            FindOriginalResolution.Resolved(
                targetId = libItem.id,
                isFolder = false,
                isLibrary = true,
                navigationPath = listOf(libSubId),
            ),
            InventoryActionLogic.resolveFindOriginal(partialState, libItemLink),
        )

        // Folder link to nested folder navigates to its parent folder so the folder row can be highlighted.
        assertEquals(
            FindOriginalResolution.Resolved(
                targetId = nestedCustomId,
                isFolder = true,
                isLibrary = false,
                navigationPath = listOf(customFolderId),
            ),
            InventoryActionLogic.resolveFindOriginal(partialState, nestedFolderLink),
        )

        // Folder link whose parent is root opens root (empty navigationPath) so the folder row is visible.
        assertEquals(
            FindOriginalResolution.Resolved(
                targetId = texturesId,
                isFolder = true,
                isLibrary = false,
                navigationPath = emptyList(),
            ),
            InventoryActionLogic.resolveFindOriginal(partialState, rootChildFolderLink),
        )

        // Folder link to Library subfolder switches to Library root (empty libraryPath) with isLibrary = true.
        assertEquals(
            FindOriginalResolution.Resolved(
                targetId = libSubId,
                isFolder = true,
                isLibrary = true,
                navigationPath = emptyList(),
            ),
            InventoryActionLogic.resolveFindOriginal(partialState, libFolderLink),
        )

        // Unloaded target while folders remain unloaded returns NotYetLoaded.
        assertEquals(
            FindOriginalResolution.NotYetLoaded(targetId = missingTargetId, isFolder = false),
            InventoryActionLogic.resolveFindOriginal(partialState, danglingLink),
        )

        // Same missing target once all folders are loaded returns Broken.
        assertEquals(
            FindOriginalResolution.Broken(targetId = missingTargetId, isFolder = false),
            InventoryActionLogic.resolveFindOriginal(fullyLoadedState, danglingLink),
        )

        // Cyclic link always returns Broken even when unloaded folders remain.
        assertEquals(
            FindOriginalResolution.Broken(targetId = cycleBId, isFolder = false),
            InventoryActionLogic.resolveFindOriginal(partialState, cycleA),
        )

        val zeroUuidFolderLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-00000000000c"),
            parentId = cofId,
            name = "Zero UUID Folder Link",
            assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
            invType = 0,
            description = "",
            assetId = UUID(0L, 0L),
        )
        val nullAssetFolderLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-00000000000d"),
            parentId = cofId,
            name = "Null Asset Folder Link",
            assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
            invType = 0,
            description = "",
            assetId = null,
        )

        // Unloaded folder link returns NotYetLoaded while folders remain unloaded, and Broken once crawl finishes.
        assertEquals(
            FindOriginalResolution.NotYetLoaded(targetId = brokenFolderLink.assetId, isFolder = true),
            InventoryActionLogic.resolveFindOriginal(partialState, brokenFolderLink),
        )
        assertEquals(
            FindOriginalResolution.Broken(targetId = brokenFolderLink.assetId, isFolder = true),
            InventoryActionLogic.resolveFindOriginal(fullyLoadedState, brokenFolderLink),
        )

        // Folder links with ZERO_UUID or null assetId always return Broken even when unloaded folders remain.
        assertEquals(
            FindOriginalResolution.Broken(targetId = UUID(0L, 0L), isFolder = true),
            InventoryActionLogic.resolveFindOriginal(partialState, zeroUuidFolderLink),
        )
        assertEquals(
            FindOriginalResolution.Broken(targetId = null, isFolder = true),
            InventoryActionLogic.resolveFindOriginal(partialState, nullAssetFolderLink),
        )

        // resolveRevealTargetById works for direct items, links, unloaded UUIDs, and purged UUIDs.
        assertEquals(
            FindOriginalResolution.Resolved(
                targetId = notecardItem.id,
                isFolder = false,
                isLibrary = false,
                navigationPath = listOf(customFolderId, nestedCustomId),
            ),
            InventoryActionLogic.resolveRevealTargetById(partialState, hop1Link.id),
        )
        assertEquals(
            FindOriginalResolution.NotYetLoaded(targetId = missingTargetId, isFolder = false),
            InventoryActionLogic.resolveRevealTargetById(partialState, missingTargetId),
        )
        assertEquals(
            FindOriginalResolution.Broken(targetId = missingTargetId, isFolder = false),
            InventoryActionLogic.resolveRevealTargetById(fullyLoadedState, missingTargetId),
        )
    }

    @Test
    fun resolveRevealTargetByIdSupportsDirectFolderAndDirectBrokenLinkReveals() {
        val rootId = UUID.randomUUID()
        val libraryRootId = UUID.randomUUID()
        val libraryClothingId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val bloatFolderId = UUID.randomUUID()
        val outfitFolderId = UUID.randomUUID()
        val unloadedFolderId = UUID.randomUUID()
        val missingFolderId = UUID.randomUUID()
        val missingAssetId = UUID.randomUUID()

        val folders = mapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            libraryRootId to InventoryFolder(libraryRootId, null, "Library", 8, 1),
            libraryClothingId to InventoryFolder(libraryClothingId, libraryRootId, "Library Clothing", 5, 1),
            clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
            bloatFolderId to InventoryFolder(bloatFolderId, clothingId, "Bloated Props", -1, 1),
            outfitFolderId to InventoryFolder(outfitFolderId, rootId, "Broken Outfit", 47, 1),
            unloadedFolderId to InventoryFolder(unloadedFolderId, rootId, "Unloaded", -1, 1),
        )
        val brokenItemLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = outfitFolderId,
            name = "Broken Jacket Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 0,
            description = "",
            assetId = missingAssetId,
        )
        val brokenFolderLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = outfitFolderId,
            name = "Broken Folder Link",
            assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
            invType = 0,
            description = "",
            assetId = missingFolderId,
        )

        val partialState = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(outfitFolderId to listOf(brokenItemLink, brokenFolderLink)),
            loaded = folders.keys - unloadedFolderId,
        )
        val fullyLoadedState = partialState.copy(loaded = folders.keys)

        // Direct folder reveal navigates to the folder's parent so InventoryScreen scrolls to & highlights the folder.
        assertEquals(
            FindOriginalResolution.Resolved(
                targetId = bloatFolderId,
                isFolder = true,
                isLibrary = false,
                navigationPath = listOf(clothingId),
            ),
            InventoryActionLogic.resolveRevealTargetById(
                state = fullyLoadedState,
                itemId = bloatFolderId,
                isFolder = true,
                followLinks = false,
            ),
        )
        // Library folder reveal sets isLibrary = true.
        assertEquals(
            FindOriginalResolution.Resolved(
                targetId = libraryClothingId,
                isFolder = true,
                isLibrary = true,
                navigationPath = emptyList(),
            ),
            InventoryActionLogic.resolveRevealTargetById(
                state = fullyLoadedState,
                itemId = libraryClothingId,
                isFolder = true,
                followLinks = false,
            ),
        )
        // Missing folder returns NotYetLoaded before crawl completion and Broken after crawl completion.
        assertEquals(
            FindOriginalResolution.NotYetLoaded(targetId = missingFolderId, isFolder = true),
            InventoryActionLogic.resolveRevealTargetById(
                state = partialState,
                itemId = missingFolderId,
                isFolder = true,
                followLinks = false,
            ),
        )
        assertEquals(
            FindOriginalResolution.Broken(targetId = missingFolderId, isFolder = true),
            InventoryActionLogic.resolveRevealTargetById(
                state = fullyLoadedState,
                itemId = missingFolderId,
                isFolder = true,
                followLinks = false,
            ),
        )
        // ZERO_UUID folder returns Broken with isFolder = true.
        assertEquals(
            FindOriginalResolution.Broken(targetId = UUID(0L, 0L), isFolder = true),
            InventoryActionLogic.resolveRevealTargetById(
                state = fullyLoadedState,
                itemId = UUID(0L, 0L),
                isFolder = true,
                followLinks = false,
            ),
        )

        // Direct item reveal (followLinks = false) highlights broken links in their parent folder instead of reporting Broken.
        assertEquals(
            FindOriginalResolution.Resolved(
                targetId = brokenItemLink.id,
                isFolder = false,
                isLibrary = false,
                navigationPath = listOf(outfitFolderId),
            ),
            InventoryActionLogic.resolveRevealTargetById(
                state = fullyLoadedState,
                itemId = brokenItemLink.id,
                isFolder = false,
                followLinks = false,
            ),
        )
        assertEquals(
            FindOriginalResolution.Resolved(
                targetId = brokenFolderLink.id,
                isFolder = false,
                isLibrary = false,
                navigationPath = listOf(outfitFolderId),
            ),
            InventoryActionLogic.resolveRevealTargetById(
                state = fullyLoadedState,
                itemId = brokenFolderLink.id,
                isFolder = false,
                followLinks = false,
            ),
        )
        // Default followLinks = true preserves link-following behavior and reports Broken for broken links.
        assertEquals(
            FindOriginalResolution.Broken(targetId = missingAssetId, isFolder = false),
            InventoryActionLogic.resolveRevealTargetById(
                state = fullyLoadedState,
                itemId = brokenItemLink.id,
            ),
        )
    }

    @Test
    fun buildHygieneTrashedEntrySnapshotsAndUndoCommandFilterFailures() {
        val rootId = UUID.randomUUID()
        val folderAId = UUID.randomUUID()
        val folderBId = UUID.randomUUID()
        val itemA = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderAId,
            name = "Dup Shirt",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 5,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val itemB = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderAId,
            name = "Failed Shirt",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 5,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                folderAId to InventoryFolder(folderAId, rootId, "Folder A", -1, 1),
                folderBId to InventoryFolder(folderBId, rootId, "Empty B", -1, 1),
            ),
            items = mapOf(folderAId to listOf(itemA, itemB)),
            loaded = setOf(rootId, folderAId, folderBId),
        )

        val snapshots = buildHygieneTrashedEntrySnapshots(
            state = state,
            folderIds = listOf(rootId, folderBId, UUID.randomUUID()),
            itemIds = listOf(itemA.id, itemB.id, UUID.randomUUID()),
        )
        assertEquals(
            listOf(
                InventoryUndoCommand.TrashedEntry(folderBId, isFolder = true, name = "Empty B", previousParentId = rootId),
                InventoryUndoCommand.TrashedEntry(itemA.id, isFolder = false, name = "Dup Shirt", previousParentId = folderAId),
                InventoryUndoCommand.TrashedEntry(itemB.id, isFolder = false, name = "Failed Shirt", previousParentId = folderAId),
            ),
            snapshots,
        )

        val partialResult = app.linkpoint.core.model.BulkInventoryResult(
            succeeded = 2,
            failed = 1,
            failedIds = setOf(itemB.id),
            succeededIds = setOf(folderBId, itemA.id),
        )
        val partialUndo = buildHygieneTrashUndoCommand(snapshots, partialResult)
        assertEquals(
            InventoryUndoCommand.Trash(
                listOf(
                    InventoryUndoCommand.TrashedEntry(folderBId, isFolder = true, name = "Empty B", previousParentId = rootId),
                    InventoryUndoCommand.TrashedEntry(itemA.id, isFolder = false, name = "Dup Shirt", previousParentId = folderAId),
                ),
            ),
            partialUndo,
        )

        val allFailedResult = app.linkpoint.core.model.BulkInventoryResult(
            succeeded = 0,
            failed = 3,
            failedIds = setOf(folderBId, itemA.id, itemB.id),
        )
        assertEquals(null, buildHygieneTrashUndoCommand(snapshots, allFailedResult))

        // Failed parent with pruned descendant absent from both failedIds and succeededIds -> no undo recorded.
        val failedParentPrunedDescendant = app.linkpoint.core.model.BulkInventoryResult(
            succeeded = 0,
            failed = 1,
            failedIds = setOf(folderBId),
            succeededIds = emptySet(),
        )
        assertEquals(null, buildHygieneTrashUndoCommand(snapshots, failedParentPrunedDescendant))

        // Partial success with pruned descendant -> only succeeded top-level target enters undo command.
        val partialPrunedDescendant = app.linkpoint.core.model.BulkInventoryResult(
            succeeded = 1,
            failed = 1,
            failedIds = setOf(folderBId),
            succeededIds = setOf(itemA.id),
        )
        assertEquals(
            InventoryUndoCommand.Trash(
                listOf(
                    InventoryUndoCommand.TrashedEntry(itemA.id, isFolder = false, name = "Dup Shirt", previousParentId = folderAId),
                ),
            ),
            buildHygieneTrashUndoCommand(snapshots, partialPrunedDescendant),
        )
    }

    @Test
    fun chipFilterSelectionActiveFilterCountTracksCategoryExtraTypesPermissionsAndTrash() {
        val empty = InventoryChipFilterSelection()
        assertEquals(0, empty.activeFilterCount)
        assertFalse(empty.hasActiveFilters)

        val withCategory = empty.selectAssetFilter(InventoryAssetFilter.CLOTHING)
        assertEquals(1, withCategory.activeFilterCount)
        assertTrue(withCategory.hasActiveFilters)

        // Switching from category to extra asset type replaces category with the extra type (still 1).
        val withSingleExtra = withCategory.toggleExtraAssetType(InventoryActionLogic.ASSET_SCRIPT)
        assertEquals(InventoryAssetFilter.ALL, withSingleExtra.filterState.assetFilter)
        assertEquals(1, withSingleExtra.activeFilterCount)

        // Adding a second extra type increases the count to 2.
        val withTwoExtras = withSingleExtra.toggleExtraAssetType(InventoryActionLogic.ASSET_SOUND)
        assertEquals(2, withTwoExtras.activeFilterCount)

        // Adding permission filters and includeTrash adds each active rule.
        val combined = withTwoExtras.copy(
            filterState = withTwoExtras.filterState.copy(
                permissionFilters = setOf(
                    InventoryPermissionFilter.COPYABLE,
                    InventoryPermissionFilter.MODIFIABLE,
                ),
                includeTrash = true,
            ),
        )
        assertEquals(5, combined.activeFilterCount)
        assertTrue(combined.hasActiveFilters)

        // Selecting a category clears extra types while preserving permissions and includeTrash.
        val categoryWithPermsAndTrash = combined.selectAssetFilter(InventoryAssetFilter.SETTINGS)
        assertEquals(4, categoryWithPermsAndTrash.activeFilterCount)

        // Selecting ALL clears category while keeping permissions (2) and includeTrash (1).
        val permsAndTrashOnly = categoryWithPermsAndTrash.selectAssetFilter(InventoryAssetFilter.ALL)
        assertEquals(3, permsAndTrashOnly.activeFilterCount)

        // Only includeTrash active counts as 1.
        val trashOnly = InventoryChipFilterSelection(
            filterState = InventoryFilterState(includeTrash = true),
        )
        assertEquals(1, trashOnly.activeFilterCount)
        assertTrue(trashOnly.hasActiveFilters)
    }

    @Test
    fun lostAndFoundCapabilitiesAndTabContextEnableEmptyOnlyOnPersonalDirectViewAndKeepBulkDeleteProtected() {
        val lostAndFoundId = UUID.fromString("00000000-0000-4000-8000-000000000010")
        val lostAndFoundSubfolderId = UUID.fromString("00000000-0000-4000-8000-000000000110")
        val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000000900")
        val libraryLostAndFoundId = UUID.fromString("00000000-0000-4000-8000-000000000910")

        val base = sampleState()
        val lostAndFoundFolder = InventoryFolder(lostAndFoundId, rootId, "Lost And Found", 16, 1)
        val lostAndFoundSubfolder = InventoryFolder(lostAndFoundSubfolderId, lostAndFoundId, "Returned Builds", -1, 1)
        val libraryRootFolder = InventoryFolder(libraryRootId, null, "Library", 8, 1)
        val libraryLostAndFoundFolder = InventoryFolder(libraryLostAndFoundId, libraryRootId, "Lost And Found", 16, 1)

        val state = base.copy(
            libraryRootId = libraryRootId,
            folders = base.folders + mapOf(
                lostAndFoundId to lostAndFoundFolder,
                lostAndFoundSubfolderId to lostAndFoundSubfolder,
                libraryRootId to libraryRootFolder,
                libraryLostAndFoundId to libraryLostAndFoundFolder,
            ),
            loaded = base.loaded + setOf(lostAndFoundId, lostAndFoundSubfolderId, libraryRootId, libraryLostAndFoundId),
        )

        // Personal Lost And Found root exposes Empty Lost and Found with confirmation while staying protected.
        val personalCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(lostAndFoundFolder))
        assertTrue(personalCaps.isProtectedSystemFolder)
        assertFalse(personalCaps.isTrashRootFolder)
        assertTrue(personalCaps.isLostAndFoundRootFolder)
        assertTrue(personalCaps.canEmptyLostAndFoundWithConfirm)
        assertFalse(personalCaps.canEmptyTrashWithConfirm)
        assertTrue(personalCaps.canCreateSubfolder)
        assertFalse(personalCaps.canRename)
        assertFalse(personalCaps.canMove)
        assertFalse(personalCaps.canMoveToTrash)
        assertFalse(personalCaps.canDeletePermanentlyWithConfirm)

        // Subfolder inside Lost And Found is not the Lost And Found root.
        val subfolderCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(lostAndFoundSubfolder))
        assertFalse(subfolderCaps.isLostAndFoundRootFolder)
        assertFalse(subfolderCaps.canEmptyLostAndFoundWithConfirm)

        // Library folder with typeDefault == 16 must never expose Empty Lost and Found.
        val libraryCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(libraryLostAndFoundFolder))
        assertTrue(libraryCaps.isProtectedSystemFolder)
        assertFalse(libraryCaps.isLostAndFoundRootFolder)
        assertFalse(libraryCaps.canEmptyLostAndFoundWithConfirm)

        // Regular folders and Trash must not expose Empty Lost and Found.
        val trashCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(state.folders[trashId]!!))
        assertFalse(trashCaps.isLostAndFoundRootFolder)
        assertFalse(trashCaps.canEmptyLostAndFoundWithConfirm)
        val customCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(state.folders[customFolderId]!!))
        assertFalse(customCaps.isLostAndFoundRootFolder)
        assertFalse(customCaps.canEmptyLostAndFoundWithConfirm)

        // Bulk delete protection must still block deleting Lost And Found.
        assertTrue(InventoryActionLogic.isProtectedForBulkDelete(state, lostAndFoundFolder))

        // Tab context enables canEmptyLostAndFound (and preserves canCreateInFolder) in direct ALL folder view.
        val directVisible = InventoryVisibleEntries(
            isGlobalSearch = false,
            folders = listOf(lostAndFoundSubfolder),
            items = emptyList(),
            isRecentView = false,
        )
        val directCtx = InventoryActionLogic.resolveTabFolderContext(
            state = state,
            tab = InventoryTab.ALL,
            allTabFolderId = lostAndFoundId,
            visible = directVisible,
        )
        assertTrue(directCtx.isLostAndFoundRoot)
        assertTrue(directCtx.canEmptyLostAndFound)
        assertFalse(directCtx.canEmptyTrash)
        assertTrue(directCtx.canCreateInFolder)

        // Hidden during global search.
        val searchCtx = InventoryActionLogic.resolveTabFolderContext(
            state = state,
            tab = InventoryTab.ALL,
            allTabFolderId = lostAndFoundId,
            visible = directVisible.copy(isGlobalSearch = true),
        )
        assertTrue(searchCtx.isLostAndFoundRoot)
        assertFalse(searchCtx.canEmptyLostAndFound)

        // Hidden during recent view.
        val recentCtx = InventoryActionLogic.resolveTabFolderContext(
            state = state,
            tab = InventoryTab.RECENT,
            allTabFolderId = lostAndFoundId,
            visible = directVisible.copy(isRecentView = true),
        )
        assertFalse(recentCtx.isLostAndFoundRoot)
        assertFalse(recentCtx.canEmptyLostAndFound)

        // Excluded for library Lost And Found folder.
        val libCtx = InventoryActionLogic.resolveTabFolderContext(
            state = state,
            tab = InventoryTab.LIBRARY,
            allTabFolderId = libraryLostAndFoundId,
            visible = directVisible,
        )
        assertFalse(libCtx.isLostAndFoundRoot)
        assertFalse(libCtx.canEmptyLostAndFound)
    }

    @Test
    fun isItemAttachedIgnoresLibraryCurrentOutfitFolder() {
        val libRootId = UUID.fromString("00000000-0000-4000-8000-000000000100")
        val libCofId = UUID.fromString("00000000-0000-4000-8000-000000000146")
        val personalCofId = UUID.fromString("00000000-0000-4000-8000-000000000246")
        val attachmentId = UUID.fromString("10000000-0000-4000-8000-000000000906")
        val attachment = InventoryItem(
            id = attachmentId,
            parentId = rootId,
            name = "Mesh Hair",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000906"),
        )
        val cofLink = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000999"),
            parentId = personalCofId,
            name = "Mesh Hair",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 6,
            description = "",
            assetId = attachmentId,
        )

        // Library COF appears BEFORE personal COF; item is linked only in personal COF -> must be attached.
        val stateWithBoth = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            folders = linkedMapOf(
                libRootId to InventoryFolder(libRootId, null, "Library", 8, 1),
                libCofId to InventoryFolder(libCofId, libRootId, "Library COF", 46, 1),
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                personalCofId to InventoryFolder(personalCofId, rootId, "Current Outfit", 46, 1),
            ),
            items = mapOf(
                rootId to listOf(attachment),
                personalCofId to listOf(cofLink),
            ),
        )
        assertTrue(InventoryActionLogic.isItemAttached(attachment, stateWithBoth, emptySet()))

        // Personal COF omitted; item link appears in Library COF -> must NOT be considered attached.
        val stateLibraryOnly = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            folders = linkedMapOf(
                libRootId to InventoryFolder(libRootId, null, "Library", 8, 1),
                libCofId to InventoryFolder(libCofId, libRootId, "Library COF", 46, 1),
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            ),
            items = mapOf(
                rootId to listOf(attachment),
                libCofId to listOf(cofLink.copy(parentId = libCofId)),
            ),
        )
        assertFalse(InventoryActionLogic.isItemAttached(attachment, stateLibraryOnly, emptySet()))
    }

    @Test
    fun canEditInventoryItemEnforcesModifyPermissionTrashLibraryAndLinkResolution() {
        val libraryRootId = UUID.fromString("00000000-0000-4000-8000-0000000000f0")
        val libraryNotesId = UUID.fromString("00000000-0000-4000-8000-0000000000f1")
        val libraryOwnerId = UUID.fromString("00000000-0000-4000-8000-0000000000ff")
        val base = sampleState()

        val editableNotecard = notecardItem.copy(
            id = UUID.fromString("30000000-0000-4000-8000-000000000001"),
            parentId = notecardsId,
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY or InventoryPermissions.PERM_TRANSFER,
        )
        val noModifyNotecard = editableNotecard.copy(
            id = UUID.fromString("30000000-0000-4000-8000-000000000002"),
            name = "No-Mod Guide",
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
        )
        val libraryNotecard = editableNotecard.copy(
            id = UUID.fromString("30000000-0000-4000-8000-000000000003"),
            parentId = libraryNotesId,
            ownerId = libraryOwnerId,
            name = "Welcome Library Note",
        )
        val trashedNotecard = editableNotecard.copy(
            id = UUID.fromString("30000000-0000-4000-8000-000000000004"),
            parentId = trashedSubfolderId,
            name = "Old Note In Trash",
        )
        val resolvedModLink = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000005"),
            parentId = customFolderId,
            name = "Link to Editable Note",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 7,
            description = "",
            assetId = editableNotecard.id,
        )
        val resolvedNoModLink = resolvedModLink.copy(
            id = UUID.fromString("30000000-0000-4000-8000-000000000006"),
            name = "Link to No-Mod Note",
            assetId = noModifyNotecard.id,
        )
        val resolvedLibraryLink = resolvedModLink.copy(
            id = UUID.fromString("30000000-0000-4000-8000-000000000007"),
            name = "Link to Library Note",
            assetId = libraryNotecard.id,
        )
        val resolvedTrashTargetLink = resolvedModLink.copy(
            id = UUID.fromString("30000000-0000-4000-8000-000000000008"),
            name = "Link to Trashed Note",
            assetId = trashedNotecard.id,
        )
        val trashedLinkToEditable = resolvedModLink.copy(
            id = UUID.fromString("30000000-0000-4000-8000-000000000009"),
            parentId = trashId,
            name = "Trashed Link to Editable Note",
            assetId = editableNotecard.id,
        )
        val unresolvedLink = resolvedModLink.copy(
            id = UUID.fromString("30000000-0000-4000-8000-00000000000a"),
            name = "Unresolved Link",
            assetId = UUID.fromString("30000000-0000-4000-8000-000000000099"),
        )

        val state = base.copy(
            libraryRootId = libraryRootId,
            libraryOwnerId = libraryOwnerId,
            folders = base.folders + mapOf(
                libraryRootId to InventoryFolder(libraryRootId, null, "Library", 8, 1),
                libraryNotesId to InventoryFolder(libraryNotesId, libraryRootId, "Notecards", 7, 1),
            ),
            items = base.items + mapOf(
                notecardsId to listOf(editableNotecard, noModifyNotecard),
                libraryNotesId to listOf(libraryNotecard),
                trashedSubfolderId to listOf(trashedItem, trashedNotecard),
                trashId to listOf(trashedLinkToEditable),
                customFolderId to listOf(
                    resolvedModLink,
                    resolvedNoModLink,
                    resolvedLibraryLink,
                    resolvedTrashTargetLink,
                    unresolvedLink,
                ),
            ),
            loaded = base.loaded + setOf(notecardsId, libraryNotesId, trashId, customFolderId),
        )

        assertTrue(InventoryActionLogic.canEditInventoryItem(state, editableNotecard))
        assertTrue(InventoryActionLogic.canEditInventoryItem(state, resolvedModLink))

        assertFalse(InventoryActionLogic.canEditInventoryItem(state, noModifyNotecard))
        assertFalse(InventoryActionLogic.canEditInventoryItem(state, libraryNotecard))
        assertFalse(InventoryActionLogic.canEditInventoryItem(state, trashedNotecard))
        assertFalse(InventoryActionLogic.canEditInventoryItem(state, resolvedNoModLink))
        assertFalse(InventoryActionLogic.canEditInventoryItem(state, resolvedLibraryLink))
        assertFalse(InventoryActionLogic.canEditInventoryItem(state, resolvedTrashTargetLink))
        assertFalse(InventoryActionLogic.canEditInventoryItem(state, trashedLinkToEditable))
        assertFalse(InventoryActionLogic.canEditInventoryItem(state, unresolvedLink))
    }

    @Test
    fun bulkCapabilitiesForDisablesWearOrAddForLinksTargetingTrashWhilePreservingDetachWhenWorn() {
        val trashedJacketId = UUID.fromString("31000000-0000-4000-8000-000000000001")
        val linkToTrashedJacketId = UUID.fromString("31000000-0000-4000-8000-000000000002")
        val liveShirtId = UUID.fromString("31000000-0000-4000-8000-000000000003")

        val trashedJacket = InventoryItem(
            id = trashedJacketId,
            parentId = trashedSubfolderId,
            name = "Trashed Jacket",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            description = "",
            assetId = UUID.fromString("32000000-0000-4000-8000-000000000001"),
            flags = WearableType.JACKET.code,
        )
        val linkToTrashedJacket = InventoryItem(
            id = linkToTrashedJacketId,
            parentId = customFolderId,
            name = "Link to Trashed Jacket",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 18,
            description = "",
            assetId = trashedJacketId,
            flags = WearableType.JACKET.code,
        )
        val liveShirt = InventoryItem(
            id = liveShirtId,
            parentId = customFolderId,
            name = "Live Shirt",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            description = "",
            assetId = UUID.fromString("32000000-0000-4000-8000-000000000003"),
            flags = WearableType.SHIRT.code,
        )
        val base = sampleState()
        val state = base.copy(
            items = base.items + mapOf(
                trashedSubfolderId to listOf(trashedItem, trashedJacket),
                customFolderId to listOf(linkToTrashedJacket, liveShirt),
            ),
        )

        val unwornCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(InventoryTarget.Item(liveShirt), InventoryTarget.Item(linkToTrashedJacket)),
        )
        assertFalse(
            "Bulk wear/add must be disabled when any selected link targets Trash",
            unwornCaps.canWearOrAdd,
        )
        assertFalse(unwornCaps.canDetach)

        // When both items are worn, Detach/Take Off stays enabled even though the jacket target is in Trash.
        val wornWearables = mapOf(
            WearableType.SHIRT to listOf(
                WornWearable(WearableType.SHIRT, liveShirt.id, liveShirt.assetId!!, liveShirt.name),
            ),
            WearableType.JACKET to listOf(
                WornWearable(WearableType.JACKET, trashedJacket.id, trashedJacket.assetId!!, trashedJacket.name),
            ),
        )
        val wornCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(InventoryTarget.Item(liveShirt), InventoryTarget.Item(linkToTrashedJacket)),
            wornWearables = wornWearables,
        )
        assertFalse(
            "Bulk wear/add must remain disabled for worn link targeting Trash",
            wornCaps.canWearOrAdd,
        )
        assertTrue(
            "Bulk detach must stay enabled for worn items whose target moved to Trash",
            wornCaps.canDetach,
        )
    }

    @Test
    fun resolveSavedOutfitItemActionsGatesWearForTrashedTargetsWhileKeepingTakeOffDetachAndRemove() {
        val outfitFolderId = UUID.fromString("33000000-0000-4000-8000-000000000001")
        val trashedJacketId = UUID.fromString("33000000-0000-4000-8000-000000000002")
        val trashedShapeId = UUID.fromString("33000000-0000-4000-8000-000000000003")
        val trashedShadesId = UUID.fromString("33000000-0000-4000-8000-000000000004")

        val trashedJacket = InventoryItem(
            id = trashedJacketId,
            parentId = trashId,
            name = "Trashed Jacket",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            description = "",
            assetId = UUID.fromString("34000000-0000-4000-8000-000000000002"),
            flags = WearableType.JACKET.code,
        )
        val trashedShape = InventoryItem(
            id = trashedShapeId,
            parentId = trashedSubfolderId,
            name = "Trashed Shape",
            assetType = InventoryActionLogic.ASSET_BODY_PART,
            invType = 18,
            description = "",
            assetId = UUID.fromString("34000000-0000-4000-8000-000000000003"),
            flags = WearableType.SHAPE.code,
        )
        val trashedShades = InventoryItem(
            id = trashedShadesId,
            parentId = trashId,
            name = "Trashed Shades",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "",
            assetId = UUID.fromString("34000000-0000-4000-8000-000000000004"),
        )
        val jacketLink = InventoryItem(
            id = UUID.fromString("35000000-0000-4000-8000-000000000002"),
            parentId = outfitFolderId,
            name = "Jacket Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 18,
            description = "",
            assetId = trashedJacketId,
            flags = WearableType.JACKET.code,
        )
        val shapeLink = InventoryItem(
            id = UUID.fromString("35000000-0000-4000-8000-000000000003"),
            parentId = outfitFolderId,
            name = "Shape Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 18,
            description = "",
            assetId = trashedShapeId,
            flags = WearableType.SHAPE.code,
        )
        val shadesLink = InventoryItem(
            id = UUID.fromString("35000000-0000-4000-8000-000000000004"),
            parentId = outfitFolderId,
            name = "Shades Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 6,
            description = "",
            assetId = trashedShadesId,
        )

        val base = sampleState()
        val state = base.copy(
            folders = base.folders + (outfitFolderId to InventoryFolder(outfitFolderId, rootId, "Trash Outfit", 47, 1)),
            items = base.items + mapOf(
                trashId to listOf(trashedJacket, trashedShades),
                trashedSubfolderId to listOf(trashedItem, trashedShape),
                outfitFolderId to listOf(jacketLink, shapeLink, shadesLink),
            ),
            loaded = base.loaded + setOf(outfitFolderId, trashId, trashedSubfolderId),
        )

        // Unworn stackable wearable link targeting Trash: no ADD/WEAR, badge flag true, remove stays active.
        val unwornJacket = InventoryActionLogic.resolveSavedOutfitItemActions(
            state = state,
            item = jacketLink,
            wornWearables = emptyMap(),
            wornAttachmentIds = emptySet(),
        )
        assertTrue(unwornJacket.isTargetInTrash)
        assertFalse(unwornJacket.canAdd)
        assertFalse(unwornJacket.canWearReplace)
        assertEquals(SavedOutfitItemPrimaryAction.NONE, unwornJacket.primaryAction)
        assertTrue(unwornJacket.canRemoveFromOutfit)
        assertTrue(unwornJacket.hasOverflowActions)

        // Unworn body-part link targeting Trash subfolder: no WEAR primary action.
        val unwornShape = InventoryActionLogic.resolveSavedOutfitItemActions(
            state = state,
            item = shapeLink,
            wornWearables = emptyMap(),
            wornAttachmentIds = emptySet(),
        )
        assertTrue(unwornShape.isTargetInTrash)
        assertFalse(unwornShape.canAdd)
        assertFalse(unwornShape.canWearReplace)
        assertEquals(SavedOutfitItemPrimaryAction.NONE, unwornShape.primaryAction)
        assertTrue(unwornShape.canRemoveFromOutfit)

        // Worn wearable whose target is in Trash: TAKE_OFF remains active, but canAdd/canWearReplace stay false.
        val wornJacket = InventoryActionLogic.resolveSavedOutfitItemActions(
            state = state,
            item = jacketLink,
            wornWearables = mapOf(
                WearableType.JACKET to listOf(
                    WornWearable(WearableType.JACKET, trashedJacket.id, trashedJacket.assetId!!, trashedJacket.name),
                ),
            ),
            wornAttachmentIds = emptySet(),
        )
        assertTrue(wornJacket.isWorn)
        assertTrue(wornJacket.isTargetInTrash)
        assertEquals(SavedOutfitItemPrimaryAction.TAKE_OFF, wornJacket.primaryAction)
        assertTrue(wornJacket.canTakeOffOrDetach)
        assertFalse(wornJacket.canAdd)
        assertFalse(wornJacket.canWearReplace)
        assertTrue(wornJacket.canRemoveFromOutfit)

        // Worn attachment whose target is in Trash: DETACH remains active, wear/add disabled.
        val wornShades = InventoryActionLogic.resolveSavedOutfitItemActions(
            state = state,
            item = shadesLink,
            wornWearables = emptyMap(),
            wornAttachmentIds = setOf(trashedShades.id),
        )
        assertTrue(wornShades.isWorn)
        assertTrue(wornShades.isTargetInTrash)
        assertEquals(SavedOutfitItemPrimaryAction.DETACH, wornShades.primaryAction)
        assertTrue(wornShades.canTakeOffOrDetach)
        assertFalse(wornShades.canAdd)
        assertFalse(wornShades.canWearReplace)
        assertTrue(wornShades.canRemoveFromOutfit)
    }
}
