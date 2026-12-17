package app.linkpoint.core

import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventorySaleType
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.scene.AreaSearchEngine
import app.linkpoint.core.scene.AreaSearchQuery
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class AreaSearchFilterTest {

    private val refPos = Vec3(128f, 128f, 30f)
    private val selfId = UUID(1L, 100L)
    private val aliceId = UUID(1L, 200L)
    private val bobId = UUID(1L, 300L)
    private val creatorAlphaId = UUID(2L, 1L)
    private val creatorBetaId = UUID(2L, 2L)
    private val buildersGroupId = UUID(3L, 1L)
    private val marketGroupId = UUID(3L, 2L)

    private val names = mapOf(
        selfId to "Self Resident",
        aliceId to "Alice Builder",
        bobId to "Bob Shopper",
        creatorAlphaId to "Alpha Studio",
        creatorBetaId to "Beta Designs",
    )

    private val groupNames = mapOf(
        buildersGroupId to "Builders United",
        marketGroupId to "Grid Market",
    )

    private fun buildFixtureScene(): Pair<SceneStore, Map<UUID, ObjectInspectInfo>> {
        val scene = SceneStore()
        val obj1Id = UUID(10L, 1L)
        val obj2Id = UUID(10L, 2L)
        val obj3Id = UUID(10L, 3L)
        val obj4Id = UUID(10L, 4L)
        val avatarId = UUID(10L, 5L)
        val bodyAttachId = UUID(10L, 6L)
        val hudAttachId = UUID(10L, 7L)

        // 1: Self-owned, Copy+Mod, not for sale, Builders United
        scene.putForTest(
            SimObject(
                localId = 1L,
                fullId = obj1Id,
                pcode = PCode.PRIM,
                ownerId = selfId,
                position = Vec3(135f, 128f, 30f),
            ),
        )
        // 2: Alice-owned, For Sale Copy L$45, nextOwner Copy only, Grid Market
        scene.putForTest(
            SimObject(
                localId = 2L,
                fullId = obj2Id,
                pcode = PCode.PRIM,
                ownerId = aliceId,
                position = Vec3(145f, 128f, 30f),
            ),
        )
        // 3: Bob-owned, For Sale Original L$120, nextOwner Mod+Trans, no Copy
        scene.putForTest(
            SimObject(
                localId = 3L,
                fullId = obj3Id,
                pcode = PCode.PRIM,
                ownerId = bobId,
                position = Vec3(130f, 128f, 30f),
            ),
        )
        // 4: Object without ObjectInspectInfo (metadata not yet loaded)
        scene.putForTest(
            SimObject(
                localId = 4L,
                fullId = obj4Id,
                pcode = PCode.PRIM,
                ownerId = aliceId,
                position = Vec3(140f, 128f, 30f),
                text = "Uninspected Crate",
            ),
        )
        // 5: Avatar at 129m
        scene.putForTest(
            SimObject(
                localId = 5L,
                fullId = avatarId,
                pcode = PCode.AVATAR,
                position = Vec3(129f, 128f, 30f),
                text = "Zed Avatar",
            ),
        )
        // 6: Body attachment on avatar 5 (1 = Chest)
        scene.putForTest(
            SimObject(
                localId = 6L,
                fullId = bodyAttachId,
                pcode = PCode.PRIM,
                parentId = 5L,
                attachmentPoint = 1,
                ownerId = aliceId,
                position = Vec3(0f, 0f, 0f),
            ),
        )
        // 7: HUD attachment on avatar 5 (34 = HUD Top Left, must always be excluded)
        scene.putForTest(
            SimObject(
                localId = 7L,
                fullId = hudAttachId,
                pcode = PCode.PRIM,
                parentId = 5L,
                attachmentPoint = 34,
                ownerId = selfId,
                position = Vec3(0f, 0f, 0f),
            ),
        )

        val inspectMap = mapOf(
            obj1Id to ObjectInspectInfo(
                objectId = obj1Id,
                creatorId = creatorAlphaId,
                ownerId = selfId,
                groupId = buildersGroupId,
                ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY,
                nextOwnerMask = InventoryPermissions.PERM_TRANSFER,
                saleType = InventorySaleType.NOT_FOR_SALE,
                salePrice = 0,
                name = "Zebra Bench",
                description = "Handcrafted oak garden bench",
            ),
            obj2Id to ObjectInspectInfo(
                objectId = obj2Id,
                creatorId = creatorBetaId,
                ownerId = aliceId,
                groupId = marketGroupId,
                ownerMask = InventoryPermissions.PERM_ALL,
                nextOwnerMask = InventoryPermissions.PERM_COPY,
                saleType = InventorySaleType.COPY,
                salePrice = 45,
                name = "Alpha Chair",
                description = "Cozy cafe chair for sale",
            ),
            obj3Id to ObjectInspectInfo(
                objectId = obj3Id,
                creatorId = creatorAlphaId,
                ownerId = bobId,
                groupId = buildersGroupId,
                ownerMask = InventoryPermissions.PERM_ALL,
                nextOwnerMask = InventoryPermissions.PERM_MODIFY or InventoryPermissions.PERM_TRANSFER,
                saleType = InventorySaleType.ORIGINAL,
                salePrice = 120,
                name = "Middle Lamp",
                description = "Antique brass lamp",
            ),
            bodyAttachId to ObjectInspectInfo(
                objectId = bodyAttachId,
                creatorId = creatorBetaId,
                ownerId = aliceId,
                groupId = marketGroupId,
                ownerMask = InventoryPermissions.PERM_COPY,
                nextOwnerMask = InventoryPermissions.PERM_COPY,
                name = "Crystal Pendant",
                description = "Worn chest necklace",
            ),
        )
        return scene to inspectMap
    }

    @Test
    fun filtersByCreatorDescriptionOwnerAndGroupAndPopulatesItemMetadata() {
        val (scene, inspectMap) = buildFixtureScene()
        val inspectLookup: (Long, UUID?) -> ObjectInspectInfo? = { _, fullId -> fullId?.let(inspectMap::get) }

        val byCreator = AreaSearchEngine.search(
            scene = scene,
            referencePos = refPos,
            query = AreaSearchQuery(creatorQuery = "alpha studio"),
            nameLookup = { names[it] },
            inspectLookup = inspectLookup,
            groupNameLookup = { groupNames[it] },
            selfId = selfId,
        )
        assertEquals(listOf(3L, 1L), byCreator.map { it.localId })
        assertEquals("Alpha Studio", byCreator.first().creatorName)
        assertEquals("Builders United", byCreator.first().groupName)
        assertEquals("Antique brass lamp", byCreator.first().description)

        val byCreatorUuid = AreaSearchEngine.search(
            scene = scene,
            referencePos = refPos,
            query = AreaSearchQuery(creatorQuery = creatorBetaId.toString()),
            nameLookup = { names[it] },
            inspectLookup = inspectLookup,
            groupNameLookup = { groupNames[it] },
            selfId = selfId,
        )
        assertEquals(listOf(2L), byCreatorUuid.map { it.localId })

        val byDescription = AreaSearchEngine.search(
            scene = scene,
            referencePos = refPos,
            query = AreaSearchQuery(descriptionQuery = "garden bench"),
            nameLookup = { names[it] },
            inspectLookup = inspectLookup,
            groupNameLookup = { groupNames[it] },
            selfId = selfId,
        )
        assertEquals(listOf(1L), byDescription.map { it.localId })

        val byGroup = AreaSearchEngine.search(
            scene = scene,
            referencePos = refPos,
            query = AreaSearchQuery(groupQuery = "grid market"),
            nameLookup = { names[it] },
            inspectLookup = inspectLookup,
            groupNameLookup = { groupNames[it] },
            selfId = selfId,
        )
        assertEquals(listOf(2L), byGroup.map { it.localId })
        assertEquals("Grid Market", byGroup.single().groupName)
        assertTrue(byGroup.single().isForSale)
        assertEquals(InventorySaleType.COPY, byGroup.single().saleType)
        assertEquals(45, byGroup.single().salePrice)

        val byOwner = AreaSearchEngine.search(
            scene = scene,
            referencePos = refPos,
            query = AreaSearchQuery(ownerQuery = "bob"),
            nameLookup = { names[it] },
            inspectLookup = inspectLookup,
            groupNameLookup = { groupNames[it] },
            selfId = selfId,
        )
        assertEquals(listOf(3L), byOwner.map { it.localId })
    }

    @Test
    fun filtersByOnlyMineAndPermissionMasksForOwnedAndNonOwnedObjects() {
        val (scene, inspectMap) = buildFixtureScene()
        val inspectLookup: (Long, UUID?) -> ObjectInspectInfo? = { _, fullId -> fullId?.let(inspectMap::get) }

        val mine = AreaSearchEngine.search(
            scene = scene,
            referencePos = refPos,
            query = AreaSearchQuery(onlyMine = true),
            nameLookup = { names[it] },
            inspectLookup = inspectLookup,
            groupNameLookup = { groupNames[it] },
            selfId = selfId,
        )
        assertEquals(listOf(1L), mine.map { it.localId })

        // Copy permission: obj1 (self-owned ownerMask has Copy) and obj2 (other-owned nextOwnerMask has Copy).
        // obj3 (nextOwnerMask has Mod+Trans, no Copy) and obj4 (no inspectInfo) must be excluded.
        val copyable = AreaSearchEngine.search(
            scene = scene,
            referencePos = refPos,
            query = AreaSearchQuery(requireCopy = true),
            nameLookup = { names[it] },
            inspectLookup = inspectLookup,
            groupNameLookup = { groupNames[it] },
            selfId = selfId,
        )
        assertEquals(listOf(1L, 2L), copyable.map { it.localId })

        // Transfer permission: obj1 ownerMask lacks Transfer (even though nextOwnerMask has it),
        // while obj3 nextOwnerMask has Transfer.
        val transferable = AreaSearchEngine.search(
            scene = scene,
            referencePos = refPos,
            query = AreaSearchQuery(requireTransfer = true),
            nameLookup = { names[it] },
            inspectLookup = inspectLookup,
            groupNameLookup = { groupNames[it] },
            selfId = selfId,
        )
        assertEquals(listOf(3L), transferable.map { it.localId })

        // Copy + Modify: only obj1 (self-owned ownerMask has Copy+Modify).
        val copyMod = AreaSearchEngine.search(
            scene = scene,
            referencePos = refPos,
            query = AreaSearchQuery(requireCopy = true, requireModify = true),
            nameLookup = { names[it] },
            inspectLookup = inspectLookup,
            groupNameLookup = { groupNames[it] },
            selfId = selfId,
        )
        assertEquals(listOf(1L), copyMod.map { it.localId })
    }

    @Test
    fun filtersByForSalePriceBoundsAttachmentsAndSortOrder() {
        val (scene, inspectMap) = buildFixtureScene()
        val inspectLookup: (Long, UUID?) -> ObjectInspectInfo? = { _, fullId -> fullId?.let(inspectMap::get) }

        val forSaleUnder50Copy = AreaSearchEngine.search(
            scene = scene,
            referencePos = refPos,
            query = AreaSearchQuery(onlyForSale = true, maxSalePrice = 50, requireCopy = true),
            nameLookup = { names[it] },
            inspectLookup = inspectLookup,
            groupNameLookup = { groupNames[it] },
            selfId = selfId,
        )
        assertEquals(listOf(2L), forSaleUnder50Copy.map { it.localId })

        val forSaleBetween50And150 = AreaSearchEngine.search(
            scene = scene,
            referencePos = refPos,
            query = AreaSearchQuery(onlyForSale = true, minSalePrice = 50, maxSalePrice = 150),
            nameLookup = { names[it] },
            inspectLookup = inspectLookup,
            groupNameLookup = { groupNames[it] },
            selfId = selfId,
        )
        assertEquals(listOf(3L), forSaleBetween50And150.map { it.localId })

        // onlyAttachments includes body attachment 6 and excludes HUD attachment 7 and world prims
        val attachmentsOnly = AreaSearchEngine.search(
            scene = scene,
            referencePos = refPos,
            query = AreaSearchQuery(onlyAttachments = true),
            nameLookup = { names[it] },
            inspectLookup = inspectLookup,
            groupNameLookup = { groupNames[it] },
            selfId = selfId,
        )
        assertEquals(listOf(6L), attachmentsOnly.map { it.localId })
        assertTrue(attachmentsOnly.single().isAttachment)

        // Alphabetical vs distance sorting on world objects
        val byDistance = AreaSearchEngine.search(
            scene = scene,
            referencePos = refPos,
            query = AreaSearchQuery(includeAvatars = false, sortByDistance = true),
            nameLookup = { names[it] },
            inspectLookup = inspectLookup,
            groupNameLookup = { groupNames[it] },
            selfId = selfId,
        )
        assertEquals(listOf(3L, 1L, 4L, 2L), byDistance.map { it.localId })

        val byName = AreaSearchEngine.search(
            scene = scene,
            referencePos = refPos,
            query = AreaSearchQuery(includeAvatars = false, sortByDistance = false),
            nameLookup = { names[it] },
            inspectLookup = inspectLookup,
            groupNameLookup = { groupNames[it] },
            selfId = selfId,
        )
        assertEquals(
            listOf("Alpha Chair", "Middle Lamp", "Uninspected Crate", "Zebra Bench"),
            byName.map { it.name },
        )
        assertFalse(byName.first().isAvatar)
    }

    @Test
    fun activeStructuredFilterCountTracksAllStructuredCriteria() {
        assertEquals(0, AreaSearchQuery().activeStructuredFilterCount())
        assertEquals(
            4,
            AreaSearchQuery(
                creatorQuery = "Alpha",
                requireCopy = true,
                onlyForSale = true,
                maxSalePrice = 50,
            ).activeStructuredFilterCount(),
        )
        assertEquals(
            1,
            AreaSearchQuery(sortByDistance = false).activeStructuredFilterCount(),
        )
    }
}
