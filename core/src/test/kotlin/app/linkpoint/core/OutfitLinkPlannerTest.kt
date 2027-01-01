package app.linkpoint.core

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.tools.ActiveGesture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class OutfitLinkPlannerTest {

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val cofId = UUID.fromString("00000000-0000-4000-8000-000000000002")
    private val clothingId = UUID.fromString("00000000-0000-4000-8000-000000000003")
    private val outfitFolderId = UUID.fromString("00000000-0000-4000-8000-000000000004")

    private fun testItem(
        id: UUID = UUID.randomUUID(),
        parentId: UUID = clothingId,
        name: String = "Item",
        assetType: Int = 5,
        invType: Int = 18,
        description: String = "",
        assetId: UUID? = null,
        flags: Int = 0,
    ) = InventoryItem(
        id = id,
        parentId = parentId,
        name = name,
        assetType = assetType,
        invType = invType,
        description = description,
        assetId = assetId,
        flags = flags,
    )

    private fun baseFolders() = mapOf(
        rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
        cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
        clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
        outfitFolderId to InventoryFolder(outfitFolderId, rootId, "My Look", 47, 1),
    )

    @Test
    fun planSkipsNullZeroCyclicAndConfirmedMissingCofLinksWhileKeepingValidLoadedAndUnloadedTargets() {
        val validShirtId = UUID.randomUUID()
        val unloadedAttachmentTargetId = UUID.randomUUID()
        val missingTargetId = UUID.randomUUID()
        val selfCycleId = UUID.randomUUID()
        val cycleAId = UUID.randomUUID()
        val cycleBId = UUID.randomUUID()
        val multiHopValidIntermediateId = UUID.randomUUID()
        val multiHopValidTargetId = UUID.randomUUID()

        val validShirt = testItem(
            id = validShirtId,
            parentId = clothingId,
            name = "Linen Shirt",
            assetType = 5,
            invType = 18,
            flags = WearableType.SHIRT.code,
        )
        val multiHopTarget = testItem(
            id = multiHopValidTargetId,
            parentId = clothingId,
            name = "Silk Pants",
            assetType = 5,
            invType = 18,
            flags = WearableType.PANTS.code,
        )
        val multiHopIntermediate = testItem(
            id = multiHopValidIntermediateId,
            parentId = clothingId,
            name = "Pants Link",
            assetType = 24,
            invType = 18,
            assetId = multiHopValidTargetId,
        )
        val cycleB = testItem(
            id = cycleBId,
            parentId = clothingId,
            name = "Cycle B",
            assetType = 24,
            invType = 18,
            assetId = cycleAId,
        )

        val cofItems = listOf(
            // AT_LINK_FOLDER base outfit marker is ignored and NOT counted as broken.
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "My Look", assetType = 25, invType = 8, assetId = outfitFolderId),
            // Valid loaded link.
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "Linen Shirt", assetType = 24, invType = 18, assetId = validShirtId),
            // Valid unloaded target (not in inventory, not confirmed missing) stays linkable without network fetch.
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "HUD Attachment", assetType = 24, invType = 6, assetId = unloadedAttachmentTargetId),
            // Valid multi-hop link chain -> resolves to final target UUID.
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "Pants Cof Link", assetType = 24, invType = 18, assetId = multiHopValidIntermediateId),
            // Broken: null assetId.
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "Null Link", assetType = 24, invType = 18, assetId = null),
            // Broken: NULL_UUID assetId.
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "Zero Link", assetType = 24, invType = 18, assetId = Messages.NULL_UUID),
            // Broken: self-cycle.
            testItem(id = selfCycleId, parentId = cofId, name = "Self Cycle", assetType = 24, invType = 18, assetId = selfCycleId),
            // Broken: multi-hop cycle A -> B -> A.
            testItem(id = cycleAId, parentId = cofId, name = "Cycle A", assetType = 24, invType = 18, assetId = cycleBId),
            // Broken: confirmed missing target.
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "Missing Target", assetType = 24, invType = 18, assetId = missingTargetId),
        )

        val inventory = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(
                clothingId to listOf(validShirt, multiHopTarget, multiHopIntermediate, cycleB),
                cofId to cofItems,
            ),
        )

        val plan = OutfitLinkPlanner.plan(
            inventory = inventory,
            cofId = cofId,
            wornWearables = emptyMap(),
            confirmedMissingItemIds = setOf(missingTargetId),
            resolveWearableSlot = { item, state ->
                val resolved = state.resolveItem(item)
                WearableType.fromCode(resolved.flags and 0xFF)
            },
        )

        assertEquals(
            listOf(validShirtId, unloadedAttachmentTargetId, multiHopValidTargetId),
            plan.desiredLinksByTarget.keys.toList(),
        )
        assertEquals(3, plan.linkRequests.size)
        assertEquals(5, plan.skippedBrokenLinkCount)
    }

    @Test
    fun planFiltersWornWearablesFallbackDeduplicatesAndPreservesLayerOrderDescriptions() {
        val shirtBottomId = UUID.randomUUID()
        val shirtTopId = UUID.randomUUID()
        val confirmedMissingWornId = UUID.randomUUID()

        val shirtBottom = testItem(
            id = shirtBottomId,
            parentId = clothingId,
            name = "Base Tee",
            assetType = 5,
            invType = 18,
            flags = WearableType.SHIRT.code,
        )
        val shirtTop = testItem(
            id = shirtTopId,
            parentId = clothingId,
            name = "Overshirt",
            assetType = 5,
            invType = 18,
            flags = WearableType.SHIRT.code,
        )
        val cofItems = listOf(
            // Bottom shirt is in COF; top shirt is only in _wornWearables fallback.
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "Base Tee", assetType = 24, invType = 18, assetId = shirtBottomId),
            // Duplicate COF link to bottom shirt should be deduplicated, not counted as broken.
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "Base Tee Dup", assetType = 24, invType = 18, assetId = shirtBottomId),
        )
        val inventory = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(
                clothingId to listOf(shirtBottom, shirtTop),
                cofId to cofItems,
            ),
        )
        val wornWearables = mapOf(
            WearableType.SHIRT to listOf(
                WornWearable(wearableType = WearableType.SHIRT, itemId = shirtBottomId, assetId = UUID.randomUUID(), name = "Base Tee"),
                WornWearable(wearableType = WearableType.SHIRT, itemId = shirtTopId, assetId = UUID.randomUUID(), name = "Overshirt"),
            ),
            WearableType.PANTS to listOf(
                WornWearable(wearableType = WearableType.PANTS, itemId = Messages.NULL_UUID, assetId = UUID.randomUUID(), name = "Zero Pants"),
                WornWearable(wearableType = WearableType.PANTS, itemId = confirmedMissingWornId, assetId = UUID.randomUUID(), name = "Missing Pants"),
            ),
        )

        val plan = OutfitLinkPlanner.plan(
            inventory = inventory,
            cofId = cofId,
            wornWearables = wornWearables,
            confirmedMissingItemIds = setOf(confirmedMissingWornId),
            resolveWearableSlot = { item, state ->
                val resolved = state.resolveItem(item)
                WearableType.fromCode(resolved.flags and 0xFF)
            },
        )

        assertEquals(listOf(shirtBottomId, shirtTopId), plan.desiredLinksByTarget.keys.toList())
        assertEquals(0, plan.skippedBrokenLinkCount)
        assertEquals("@400", plan.desiredLinksByTarget[shirtBottomId]?.description)
        assertEquals("@401", plan.desiredLinksByTarget[shirtTopId]?.description)
        assertEquals("@400", plan.desiredWearableDescriptions[shirtBottomId])
        assertEquals("@401", plan.desiredWearableDescriptions[shirtTopId])
    }

    @Test
    fun planReturnsEmptyLinksAndSkippedCountWhenEveryCofLinkIsBroken() {
        val missingId = UUID.randomUUID()
        val selfCycleId = UUID.randomUUID()
        val cofItems = listOf(
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "Null Link", assetType = 24, invType = 18, assetId = null),
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "Zero Link", assetType = 24, invType = 18, assetId = Messages.NULL_UUID),
            testItem(id = selfCycleId, parentId = cofId, name = "Self Cycle", assetType = 24, invType = 18, assetId = selfCycleId),
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "Missing Link", assetType = 24, invType = 18, assetId = missingId),
        )
        val inventory = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(cofId to cofItems),
        )

        val plan = OutfitLinkPlanner.plan(
            inventory = inventory,
            cofId = cofId,
            wornWearables = emptyMap(),
            confirmedMissingItemIds = setOf(missingId),
            resolveWearableSlot = { _, _ -> null },
        )

        assertTrue(plan.desiredLinksByTarget.isEmpty())
        assertTrue(plan.linkRequests.isEmpty())
        assertTrue(plan.desiredWearableDescriptions.isEmpty())
        assertEquals(4, plan.skippedBrokenLinkCount)
    }

    @Test
    fun planReconcilesActiveGesturesAndExcludesInactiveLibraryAndConfirmedMissingGestures() {
        val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000000099")
        val libraryGesturesId = UUID.fromString("00000000-0000-4000-8000-000000000098")
        val gesturesFolderId = UUID.fromString("00000000-0000-4000-8000-000000000005")

        val activeCofGestureId = UUID.randomUUID()
        val inactiveCofGestureId = UUID.randomUUID()
        val unlinkedActiveGestureId = UUID.randomUUID()
        val libraryGestureId = UUID.randomUUID()
        val confirmedMissingGestureId = UUID.randomUUID()

        val activeCofGesture = testItem(
            id = activeCofGestureId,
            parentId = gesturesFolderId,
            name = "Wave",
            assetType = 21,
            invType = 0,
            description = "Friendly wave",
            assetId = UUID.randomUUID(),
        )
        val inactiveCofGesture = testItem(
            id = inactiveCofGestureId,
            parentId = gesturesFolderId,
            name = "Stale Dance",
            assetType = 21,
            invType = 20,
            assetId = UUID.randomUUID(),
        )
        val unlinkedActiveGesture = testItem(
            id = unlinkedActiveGestureId,
            parentId = gesturesFolderId,
            name = "Cheer",
            assetType = 21,
            invType = 20,
            description = "Victory cheer",
            assetId = UUID.randomUUID(),
        )
        val libraryGesture = testItem(
            id = libraryGestureId,
            parentId = libraryGesturesId,
            name = "Library Bow",
            assetType = 21,
            invType = 20,
            assetId = UUID.randomUUID(),
        )

        val cofItems = listOf(
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "Wave", assetType = 24, invType = 0, assetId = activeCofGestureId),
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "Stale Dance", assetType = 24, invType = 20, assetId = inactiveCofGestureId),
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "Library Bow", assetType = 24, invType = 20, assetId = libraryGestureId),
        )

        val inventory = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = baseFolders() + mapOf(
                gesturesFolderId to InventoryFolder(gesturesFolderId, rootId, "Gestures", 21, 1),
                libraryRootId to InventoryFolder(libraryRootId, UUID(0, 0), "Library", 8, 1),
                libraryGesturesId to InventoryFolder(libraryGesturesId, libraryRootId, "Library Gestures", 21, 1),
            ),
            items = mapOf(
                gesturesFolderId to listOf(activeCofGesture, inactiveCofGesture, unlinkedActiveGesture),
                libraryGesturesId to listOf(libraryGesture),
                cofId to cofItems,
            ),
        )

        val activeGestures = listOf(
            ActiveGesture(itemId = activeCofGestureId, assetId = activeCofGesture.assetId!!, name = "Wave"),
            ActiveGesture(itemId = unlinkedActiveGestureId, assetId = unlinkedActiveGesture.assetId!!, name = "Cheer"),
            ActiveGesture(itemId = libraryGestureId, assetId = libraryGesture.assetId!!, name = "Library Bow"),
            ActiveGesture(itemId = confirmedMissingGestureId, assetId = UUID.randomUUID(), name = "Missing Gesture"),
        )

        val plan = OutfitLinkPlanner.plan(
            inventory = inventory,
            cofId = cofId,
            wornWearables = emptyMap(),
            confirmedMissingItemIds = setOf(confirmedMissingGestureId),
            activeGestures = activeGestures,
            resolveWearableSlot = { _, _ -> null },
        )

        assertEquals(listOf(activeCofGestureId, unlinkedActiveGestureId), plan.desiredLinksByTarget.keys.toList())
        assertEquals(20, plan.desiredLinksByTarget[activeCofGestureId]?.invType)
        assertEquals(20, plan.desiredLinksByTarget[unlinkedActiveGestureId]?.invType)
        assertEquals("Victory cheer", plan.desiredLinksByTarget[unlinkedActiveGestureId]?.description)
        assertEquals(0, plan.skippedBrokenLinkCount)
        assertEquals(1, plan.skippedLibraryItemCount)
    }

    @Test
    fun planKeepsLoadedCofWornWearableAndActiveGestureTargetsEvenIfInConfirmedMissingSet() {
        val gesturesFolderId = UUID.fromString("00000000-0000-4000-8000-000000000005")
        val loadedCofShirtId = UUID.randomUUID()
        val loadedWornPantsId = UUID.randomUUID()
        val loadedActiveGestureId = UUID.randomUUID()
        val unloadedMissingCofId = UUID.randomUUID()
        val unloadedMissingWornId = UUID.randomUUID()
        val unloadedMissingGestureId = UUID.randomUUID()

        val loadedShirt = testItem(
            id = loadedCofShirtId,
            parentId = clothingId,
            name = "Loaded Shirt",
            assetType = 5,
            invType = 18,
            flags = WearableType.SHIRT.code,
        )
        val loadedPants = testItem(
            id = loadedWornPantsId,
            parentId = clothingId,
            name = "Loaded Pants",
            assetType = 5,
            invType = 18,
            flags = WearableType.PANTS.code,
        )
        val loadedGesture = testItem(
            id = loadedActiveGestureId,
            parentId = gesturesFolderId,
            name = "Loaded Wave",
            assetType = 21,
            invType = 20,
            assetId = UUID.randomUUID(),
        )
        val cofItems = listOf(
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "Loaded Shirt", assetType = 24, invType = 18, assetId = loadedCofShirtId),
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "Unloaded Missing", assetType = 24, invType = 18, assetId = unloadedMissingCofId),
        )
        val inventory = InventoryState(
            rootId = rootId,
            folders = baseFolders() + (gesturesFolderId to InventoryFolder(gesturesFolderId, rootId, "Gestures", 21, 1)),
            items = mapOf(
                clothingId to listOf(loadedShirt, loadedPants),
                gesturesFolderId to listOf(loadedGesture),
                cofId to cofItems,
            ),
        )
        val wornWearables = mapOf(
            WearableType.PANTS to listOf(
                WornWearable(wearableType = WearableType.PANTS, itemId = loadedWornPantsId, assetId = UUID.randomUUID(), name = "Loaded Pants"),
                WornWearable(wearableType = WearableType.PANTS, itemId = unloadedMissingWornId, assetId = UUID.randomUUID(), name = "Missing Pants"),
            ),
        )
        val activeGestures = listOf(
            ActiveGesture(itemId = loadedActiveGestureId, assetId = loadedGesture.assetId!!, name = "Loaded Wave"),
            ActiveGesture(itemId = unloadedMissingGestureId, assetId = UUID.randomUUID(), name = "Missing Gesture"),
        )
        val staleConfirmedMissing = setOf(
            loadedCofShirtId,
            loadedWornPantsId,
            loadedActiveGestureId,
            unloadedMissingCofId,
            unloadedMissingWornId,
            unloadedMissingGestureId,
        )

        val plan = OutfitLinkPlanner.plan(
            inventory = inventory,
            cofId = cofId,
            wornWearables = wornWearables,
            confirmedMissingItemIds = staleConfirmedMissing,
            activeGestures = activeGestures,
            resolveWearableSlot = { item, state ->
                val resolved = state.resolveItem(item)
                WearableType.fromCode(resolved.flags and 0xFF)
            },
        )

        assertEquals(
            listOf(loadedCofShirtId, loadedWornPantsId, loadedActiveGestureId),
            plan.desiredLinksByTarget.keys.toList(),
        )
        assertEquals(1, plan.skippedBrokenLinkCount)
        assertEquals(0, plan.skippedLibraryItemCount)
    }

    @Test
    fun planExcludesLibraryWearablesAndAttachmentsInWornItemsAndWornWearablesAndCountsUniqueSkippedItems() {
        val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000000099")
        val libraryClothingId = UUID.fromString("00000000-0000-4000-8000-000000000097")
        val libraryObjectsId = UUID.fromString("00000000-0000-4000-8000-000000000096")

        val personalShirtId = UUID.randomUUID()
        val libraryCofWearableId = UUID.randomUUID()
        val libraryCofAttachmentId = UUID.randomUUID()
        val libraryFallbackWearableId = UUID.randomUUID()
        val personalFallbackPantsId = UUID.randomUUID()

        val personalShirt = testItem(
            id = personalShirtId,
            parentId = clothingId,
            name = "Personal Shirt",
            assetType = 5,
            invType = 18,
            flags = WearableType.SHIRT.code,
        )
        val personalFallbackPants = testItem(
            id = personalFallbackPantsId,
            parentId = clothingId,
            name = "Personal Pants",
            assetType = 5,
            invType = 18,
            flags = WearableType.PANTS.code,
        )
        val libraryCofWearable = testItem(
            id = libraryCofWearableId,
            parentId = libraryClothingId,
            name = "Starter Shape",
            assetType = 13,
            invType = 18,
            flags = WearableType.SHAPE.code,
        )
        val libraryCofAttachment = testItem(
            id = libraryCofAttachmentId,
            parentId = libraryObjectsId,
            name = "Starter Hair Attachment",
            assetType = 6,
            invType = 6,
        )
        val libraryFallbackWearable = testItem(
            id = libraryFallbackWearableId,
            parentId = libraryClothingId,
            name = "Starter Skin",
            assetType = 13,
            invType = 18,
            flags = WearableType.SKIN.code,
        )

        val cofItems = listOf(
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "Personal Shirt", assetType = 24, invType = 18, assetId = personalShirtId),
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "Starter Shape", assetType = 24, invType = 18, assetId = libraryCofWearableId),
            // Duplicate COF link to the same Library wearable must not double-count.
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "Starter Shape Dup", assetType = 24, invType = 18, assetId = libraryCofWearableId),
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "Starter Hair Attachment", assetType = 24, invType = 6, assetId = libraryCofAttachmentId),
        )

        val inventory = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = baseFolders() + mapOf(
                libraryRootId to InventoryFolder(libraryRootId, UUID(0, 0), "Library", 8, 1),
                libraryClothingId to InventoryFolder(libraryClothingId, libraryRootId, "Clothing", 5, 1),
                libraryObjectsId to InventoryFolder(libraryObjectsId, libraryRootId, "Objects", 6, 1),
            ),
            items = mapOf(
                clothingId to listOf(personalShirt, personalFallbackPants),
                libraryClothingId to listOf(libraryCofWearable, libraryFallbackWearable),
                libraryObjectsId to listOf(libraryCofAttachment),
                cofId to cofItems,
            ),
        )

        val wornWearables = mapOf(
            WearableType.SHAPE to listOf(
                // Also present in COF; must be deduplicated in skippedLibraryItemCount.
                WornWearable(wearableType = WearableType.SHAPE, itemId = libraryCofWearableId, assetId = UUID.randomUUID(), name = "Starter Shape"),
            ),
            WearableType.SKIN to listOf(
                // Present only in wornWearables fallback.
                WornWearable(wearableType = WearableType.SKIN, itemId = libraryFallbackWearableId, assetId = UUID.randomUUID(), name = "Starter Skin"),
            ),
            WearableType.PANTS to listOf(
                WornWearable(wearableType = WearableType.PANTS, itemId = personalFallbackPantsId, assetId = UUID.randomUUID(), name = "Personal Pants"),
            ),
        )

        val plan = OutfitLinkPlanner.plan(
            inventory = inventory,
            cofId = cofId,
            wornWearables = wornWearables,
            confirmedMissingItemIds = emptySet(),
            resolveWearableSlot = { item, state ->
                val resolved = state.resolveItem(item)
                WearableType.fromCode(resolved.flags and 0xFF)
            },
        )

        assertEquals(
            listOf(personalShirtId, personalFallbackPantsId),
            plan.desiredLinksByTarget.keys.toList(),
        )
        assertEquals(0, plan.skippedBrokenLinkCount)
        assertEquals(3, plan.skippedLibraryItemCount)
    }

    @Test
    fun planReturnsEmptyLinksAndSkippedLibraryCountWhenEveryWornItemIsFromLibrary() {
        val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000000099")
        val libraryClothingId = UUID.fromString("00000000-0000-4000-8000-000000000097")
        val libraryShapeId = UUID.randomUUID()
        val libraryShirtId = UUID.randomUUID()

        val libraryShape = testItem(
            id = libraryShapeId,
            parentId = libraryClothingId,
            name = "Starter Shape",
            assetType = 13,
            invType = 18,
            flags = WearableType.SHAPE.code,
        )
        val libraryShirt = testItem(
            id = libraryShirtId,
            parentId = libraryClothingId,
            name = "Starter Shirt",
            assetType = 5,
            invType = 18,
            flags = WearableType.SHIRT.code,
        )

        val inventory = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = baseFolders() + mapOf(
                libraryRootId to InventoryFolder(libraryRootId, UUID(0, 0), "Library", 8, 1),
                libraryClothingId to InventoryFolder(libraryClothingId, libraryRootId, "Clothing", 5, 1),
            ),
            items = mapOf(
                libraryClothingId to listOf(libraryShape, libraryShirt),
                cofId to listOf(
                    testItem(id = UUID.randomUUID(), parentId = cofId, name = "Starter Shirt", assetType = 24, invType = 18, assetId = libraryShirtId),
                ),
            ),
        )

        val wornWearables = mapOf(
            WearableType.SHAPE to listOf(
                WornWearable(wearableType = WearableType.SHAPE, itemId = libraryShapeId, assetId = UUID.randomUUID(), name = "Starter Shape"),
            ),
        )

        val plan = OutfitLinkPlanner.plan(
            inventory = inventory,
            cofId = cofId,
            wornWearables = wornWearables,
            confirmedMissingItemIds = emptySet(),
            resolveWearableSlot = { item, state ->
                val resolved = state.resolveItem(item)
                WearableType.fromCode(resolved.flags and 0xFF)
            },
        )

        assertTrue(plan.desiredLinksByTarget.isEmpty())
        assertTrue(plan.linkRequests.isEmpty())
        assertTrue(plan.desiredWearableDescriptions.isEmpty())
        assertEquals(0, plan.skippedBrokenLinkCount)
        assertEquals(2, plan.skippedLibraryItemCount)
    }

    @Test
    fun planReconcilesLivePermanentAttachmentsAppendsMissingAndFiltersStaleCofLinks() {
        val objectsFolderId = UUID.fromString("00000000-0000-4000-8000-000000000006")
        val shirtId = UUID.randomUUID()
        val wornCofObjectId = UUID.randomUUID()
        val detachedCofObjectId = UUID.randomUUID()
        val detachedCofMeshId = UUID.randomUUID()
        val detachedUnloadedCofObjectId = UUID.randomUUID()
        val unlinkedLiveLoadedId = UUID.randomUUID()
        val unlinkedLiveUnloadedId = UUID.randomUUID()

        val shirt = testItem(
            id = shirtId,
            parentId = clothingId,
            name = "Shirt",
            assetType = 5,
            invType = 18,
            flags = WearableType.SHIRT.code,
        )
        val wornCofObject = testItem(
            id = wornCofObjectId,
            parentId = objectsFolderId,
            name = "Mesh Hair",
            assetType = 6,
            invType = 6,
            description = "Main hair",
        )
        val detachedCofObject = testItem(
            id = detachedCofObjectId,
            parentId = objectsFolderId,
            name = "Detached Scarf",
            assetType = 6,
            invType = 6,
        )
        val detachedCofMesh = testItem(
            id = detachedCofMeshId,
            parentId = objectsFolderId,
            name = "Detached Mesh Hat",
            assetType = 49,
            invType = 6,
        )
        val unlinkedLiveLoaded = testItem(
            id = unlinkedLiveLoadedId,
            parentId = objectsFolderId,
            name = "Login HUD",
            assetType = 6,
            invType = 17,
            description = "Body HUD",
        )

        val cofItems = listOf(
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "Shirt", assetType = 24, invType = 18, assetId = shirtId),
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "Mesh Hair", assetType = 24, invType = 6, assetId = wornCofObjectId),
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "Detached Scarf", assetType = 24, invType = 6, assetId = detachedCofObjectId),
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "Detached Mesh Hat", assetType = 24, invType = 6, assetId = detachedCofMeshId),
            testItem(id = UUID.randomUUID(), parentId = cofId, name = "Detached Unloaded Prop", assetType = 24, invType = 6, assetId = detachedUnloadedCofObjectId),
        )

        val inventory = InventoryState(
            rootId = rootId,
            folders = baseFolders() + (objectsFolderId to InventoryFolder(objectsFolderId, rootId, "Objects", 6, 1)),
            items = mapOf(
                clothingId to listOf(shirt),
                objectsFolderId to listOf(wornCofObject, detachedCofObject, detachedCofMesh, unlinkedLiveLoaded),
                cofId to cofItems,
            ),
        )

        val plan = OutfitLinkPlanner.plan(
            inventory = inventory,
            cofId = cofId,
            wornWearables = emptyMap(),
            confirmedMissingItemIds = emptySet(),
            liveWornAttachments = listOf(
                LiveWornAttachment(itemId = wornCofObjectId, name = "Mesh Hair", pointId = 2),
                LiveWornAttachment(itemId = unlinkedLiveLoadedId, name = "Fallback HUD Name", pointId = AttachmentPoint.HUD_CENTER),
                LiveWornAttachment(itemId = unlinkedLiveUnloadedId, name = "Unloaded Wings", pointId = 1),
            ),
            resolveWearableSlot = { item, state ->
                val resolved = state.resolveItem(item)
                if (resolved.assetType == 5 || resolved.assetType == 13) WearableType.fromCode(resolved.flags and 0xFF) else null
            },
        )

        assertEquals(
            listOf(shirtId, wornCofObjectId, unlinkedLiveLoadedId, unlinkedLiveUnloadedId),
            plan.desiredLinksByTarget.keys.toList(),
        )
        assertEquals(17, plan.desiredLinksByTarget[unlinkedLiveLoadedId]?.invType)
        assertEquals("Login HUD", plan.desiredLinksByTarget[unlinkedLiveLoadedId]?.name)
        assertEquals("Body HUD", plan.desiredLinksByTarget[unlinkedLiveLoadedId]?.description)
        assertEquals(6, plan.desiredLinksByTarget[unlinkedLiveUnloadedId]?.invType)
        assertEquals("Unloaded Wings", plan.desiredLinksByTarget[unlinkedLiveUnloadedId]?.name)
        assertEquals(0, plan.skippedBrokenLinkCount)
        assertEquals(0, plan.skippedLibraryItemCount)
    }

    @Test
    fun planExcludesLibraryConfirmedMissingAndNullLiveAttachmentsAndPreservesCofWhenLiveStateNull() {
        val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000000099")
        val libraryObjectsId = UUID.fromString("00000000-0000-4000-8000-000000000096")
        val objectsFolderId = UUID.fromString("00000000-0000-4000-8000-000000000006")

        val cofAttachmentId = UUID.randomUUID()
        val libraryLiveAttachmentId = UUID.randomUUID()
        val missingLiveAttachmentId = UUID.randomUUID()
        val loadedConfirmedMissingId = UUID.randomUUID()

        val cofAttachment = testItem(
            id = cofAttachmentId,
            parentId = objectsFolderId,
            name = "COF Ring",
            assetType = 6,
            invType = 6,
        )
        val libraryLiveAttachment = testItem(
            id = libraryLiveAttachmentId,
            parentId = libraryObjectsId,
            name = "Starter Library Hair",
            assetType = 6,
            invType = 6,
        )
        val loadedConfirmedMissing = testItem(
            id = loadedConfirmedMissingId,
            parentId = objectsFolderId,
            name = "Loaded Bracelet",
            assetType = 6,
            invType = 6,
        )

        val inventory = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = baseFolders() + mapOf(
                objectsFolderId to InventoryFolder(objectsFolderId, rootId, "Objects", 6, 1),
                libraryRootId to InventoryFolder(libraryRootId, UUID(0, 0), "Library", 8, 1),
                libraryObjectsId to InventoryFolder(libraryObjectsId, libraryRootId, "Objects", 6, 1),
            ),
            items = mapOf(
                objectsFolderId to listOf(cofAttachment, loadedConfirmedMissing),
                libraryObjectsId to listOf(libraryLiveAttachment),
                cofId to listOf(
                    testItem(id = UUID.randomUUID(), parentId = cofId, name = "COF Ring", assetType = 24, invType = 6, assetId = cofAttachmentId),
                ),
            ),
        )

        // When liveWornAttachments is null (uninitialized live state), valid COF attachment links are preserved.
        val uninitializedPlan = OutfitLinkPlanner.plan(
            inventory = inventory,
            cofId = cofId,
            wornWearables = emptyMap(),
            confirmedMissingItemIds = emptySet(),
            liveWornAttachments = null,
            resolveWearableSlot = { _, _ -> null },
        )
        assertEquals(listOf(cofAttachmentId), uninitializedPlan.desiredLinksByTarget.keys.toList())

        // When liveWornAttachments is supplied, detached COF attachment is omitted, NULL_UUID / Library /
        // unloaded confirmedMissing are skipped, and loaded item remains included.
        val reconciledPlan = OutfitLinkPlanner.plan(
            inventory = inventory,
            cofId = cofId,
            wornWearables = emptyMap(),
            confirmedMissingItemIds = setOf(missingLiveAttachmentId, loadedConfirmedMissingId),
            liveWornAttachments = listOf(
                LiveWornAttachment(itemId = Messages.NULL_UUID, name = "Zero"),
                LiveWornAttachment(itemId = libraryLiveAttachmentId, name = "Starter Library Hair"),
                LiveWornAttachment(itemId = missingLiveAttachmentId, name = "Missing Prop"),
                LiveWornAttachment(itemId = loadedConfirmedMissingId, name = "Loaded Bracelet"),
            ),
            resolveWearableSlot = { _, _ -> null },
        )
        assertEquals(listOf(loadedConfirmedMissingId), reconciledPlan.desiredLinksByTarget.keys.toList())
        assertEquals(0, reconciledPlan.skippedBrokenLinkCount)
        assertEquals(1, reconciledPlan.skippedLibraryItemCount)
    }

    @Test
    fun livePermanentAttachmentCollectorExcludesTemporaryWorldOnlyAndDetachedAndTracksInitialization() {
        val selfId = UUID.randomUUID()
        val selfLocalId = 100L
        val objectsFolderId = UUID.fromString("00000000-0000-4000-8000-000000000006")
        val permanentItemId = UUID.randomUUID()
        val tempItemId = UUID.randomUUID()
        val worldOnlyFullId = UUID.randomUUID()
        val recentlyDetachedId = UUID.randomUUID()

        val inventory = InventoryState(
            rootId = rootId,
            folders = baseFolders() + (objectsFolderId to InventoryFolder(objectsFolderId, rootId, "Objects", 6, 1)),
            items = mapOf(
                objectsFolderId to listOf(
                    testItem(id = permanentItemId, parentId = objectsFolderId, name = "Permanent Wings", assetType = 6, invType = 6),
                    testItem(id = tempItemId, parentId = objectsFolderId, name = "Temp Experience Prop", assetType = 6, invType = 6),
                ),
            ),
        )

        // Empty scene (no avatar root) + empty attachedItemIds -> uninitialized (returns null planner input).
        val uninitialized = LivePermanentAttachmentCollector.collect(
            inventory = inventory,
            attachedItemIds = emptySet(),
            scene = SceneStore(),
            selfId = selfId,
            resolveWearableSlot = { _, _ -> null },
        )
        assertFalse(uninitialized.isInitialized)
        assertNull(uninitialized.toPlannerInputOrNull())

        // Populated scene with avatar root -> initialized; filters out temporary, world-only, and recently detached items.
        val scene = SceneStore()
        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        scene.putForTest(
            SimObject(
                localId = 101L,
                fullId = UUID.randomUUID(),
                parentId = selfLocalId,
                attachmentPoint = 1,
                attachItemId = permanentItemId,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 102L,
                fullId = UUID.randomUUID(),
                parentId = selfLocalId,
                attachmentPoint = 5,
                attachItemId = tempItemId,
                updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 103L,
                fullId = worldOnlyFullId,
                parentId = selfLocalId,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                attachItemId = null,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 104L,
                fullId = UUID.randomUUID(),
                parentId = selfLocalId,
                attachmentPoint = 6,
                attachItemId = recentlyDetachedId,
            ),
        )

        val initialized = LivePermanentAttachmentCollector.collect(
            inventory = inventory,
            attachedItemIds = setOf(permanentItemId, tempItemId, worldOnlyFullId, recentlyDetachedId),
            scene = scene,
            selfId = selfId,
            resolveWearableSlot = { _, _ -> null },
            isRecentlyDetachedSceneObject = { it.attachItemId == recentlyDetachedId },
            isRecentlyDetachedId = { it == recentlyDetachedId },
        )
        assertTrue(initialized.isInitialized)
        val planned = initialized.toPlannerInputOrNull().orEmpty()
        assertEquals(listOf(permanentItemId), planned.map { it.itemId })
        assertEquals("Permanent Wings", planned.single().name)
    }
}
