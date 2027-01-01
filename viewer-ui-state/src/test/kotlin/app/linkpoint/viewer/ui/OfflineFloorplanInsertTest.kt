package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.CategoryDefaultPermissions
import app.linkpoint.core.model.DefaultCreationPermissions
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.FloorplanCompiler
import app.linkpoint.core.scene.FloorplanDocument
import app.linkpoint.core.scene.FloorplanGeometryUtils
import app.linkpoint.core.scene.FloorplanLinkMode
import app.linkpoint.core.scene.FloorplanOpening
import app.linkpoint.core.scene.FloorplanOpeningKind
import app.linkpoint.core.scene.FloorplanSlabOptions
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.PrimAlignSolver
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.viewer.world.shared.GizmoBuildTransformUpdate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class OfflineFloorplanInsertTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun insertCompiledFloorplanRemapsIdsPreservesLinksetAndSupportsSingleStepUndoRedo() {
        val state = OfflineBuildStudioState()
        val existingPrim = state.createPrimFromPreset(PrimPreset.BOX)
        assertEquals(1, state.primsSnapshot().size)

        val walls = FloorplanGeometryUtils.createRectangularRoomWalls(10f, 8f).toMutableList()
        walls[0] = walls[0].copy(
            openings = listOf(
                FloorplanOpening(id = "door_1", kind = FloorplanOpeningKind.DOORWAY, offsetMeters = 5f),
            ),
        )
        val compiled = FloorplanCompiler.compile(
            FloorplanDocument(
                name = "Studio Shell",
                walls = walls,
                slabs = FloorplanSlabOptions(includeFloor = true, includeCeiling = false),
            ),
        )

        val result = state.insertPrimforgeProject(compiled.project, label = "Insert Studio Shell")
        assertTrue(result.isSuccess)
        assertEquals(compiled.totalPrimCount, result.insertedLocalIds.size)
        assertEquals(1, result.rootLocalIds.size)
        assertFalse(existingPrim.localId in result.insertedLocalIds)
        assertEquals(1 + compiled.totalPrimCount, state.primsSnapshot().size)

        // Root prim should land near DEFAULT_SPAWN_ORIGIN (128, 128, 25) instead of (0, 0, 0.1).
        val rootId = result.rootLocalIds.single()
        val rootObj = state.scene.get(rootId)!!
        assertEquals(OfflineBuildStudioState.DEFAULT_ORIGIN_X, rootObj.position.x, 0.01f)
        assertEquals(OfflineBuildStudioState.DEFAULT_ORIGIN_Y, rootObj.position.y, 0.01f)
        assertEquals(OfflineBuildStudioState.DEFAULT_ORIGIN_Z, rootObj.position.z, 2.0f)

        // All non-root inserted prims should point to the newly allocated root local ID
        // and preserve parent-local child coordinates untouched.
        val sourceChildrenByLinkOrder = compiled.project.prims
            .filter { it.parentId != 0L }
            .associateBy { it.linkOrder }
        for (localId in result.insertedLocalIds) {
            val obj = state.scene.get(localId)!!
            if (localId == rootId) {
                assertEquals(0L, obj.parentId)
            } else {
                assertEquals(rootId, obj.parentId)
                val sourceChild = sourceChildrenByLinkOrder.getValue(state.linkOrderFor(localId))
                assertEquals(sourceChild.x, obj.position.x, 0.001f)
                assertEquals(sourceChild.y, obj.position.y, 0.001f)
                assertEquals(sourceChild.z, obj.position.z, 0.001f)
            }
        }

        // Single Undo removes the entire floorplan while keeping the pre-existing prim.
        assertTrue(state.canUndo)
        val _ = state.undo()
        assertEquals(1, state.primsSnapshot().size)
        assertEquals(existingPrim.localId, state.primsSnapshot().single().localId)

        // Single Redo restores the entire floorplan.
        assertTrue(state.canRedo)
        val _ = state.redo()
        assertEquals(1 + compiled.totalPrimCount, state.primsSnapshot().size)
    }

    @Test
    fun insertSlablessAndAutoPartitionedFloorplanKeepsRootsInBoundsAndPreservesOffsetsOnMove() {
        // 1. Slab-less single-linkset floorplan (compiled root has negative Y).
        val slablessState = OfflineBuildStudioState()
        val slablessCompiled = FloorplanCompiler.compile(
            FloorplanDocument(
                name = "Slabless Room",
                walls = FloorplanGeometryUtils.createRectangularRoomWalls(12f, 10f),
                slabs = FloorplanSlabOptions(includeFloor = false, includeCeiling = false),
            ),
        )
        val slablessResult = slablessState.insertPrimforgeProject(slablessCompiled.project)
        assertTrue(slablessResult.isSuccess)
        for (rootId in slablessResult.rootLocalIds) {
            val pos = slablessState.scene.get(rootId)!!.position
            assertTrue("Expected root X in 0..256, got ${pos.x}", pos.x in 0f..PrimAlignSolver.DEFAULT_REGION_SIZE_X)
            assertTrue("Expected root Y in 0..256, got ${pos.y}", pos.y in 0f..PrimAlignSolver.DEFAULT_REGION_SIZE_Y)
            assertTrue("Expected root Z in 0..4096, got ${pos.z}", pos.z in 0f..PrimAlignSolver.DEFAULT_MAX_REGION_Z)
        }

        // 2. Large auto-partitioned floorplan producing multiple roots with negative source coordinates.
        val partitionedState = OfflineBuildStudioState()
        val partitionedCompiled = FloorplanCompiler.compile(
            FloorplanDocument(
                name = "Large Hall",
                walls = FloorplanGeometryUtils.createRectangularRoomWalls(90f, 70f),
                slabs = FloorplanSlabOptions(includeFloor = false, includeCeiling = false),
                linkMode = FloorplanLinkMode.AUTO_PARTITION_LINKSETS,
            ),
        )
        val sourceRoots = partitionedCompiled.project.prims.filter { it.parentId == 0L }
        assertTrue("Expected multiple partitioned roots", sourceRoots.size > 1)
        assertTrue("Expected at least one negative compiled root coord", sourceRoots.any { it.x < 0f || it.y < 0f })

        val partitionedResult = partitionedState.insertPrimforgeProject(partitionedCompiled.project)
        assertTrue(partitionedResult.isSuccess)
        assertEquals(sourceRoots.size, partitionedResult.rootLocalIds.size)

        val insertedRootsBeforeMove = partitionedResult.rootLocalIds.map { partitionedState.scene.get(it)!! }
        for (root in insertedRootsBeforeMove) {
            assertTrue("Expected root X in 0..256, got ${root.position.x}", root.position.x in 0f..PrimAlignSolver.DEFAULT_REGION_SIZE_X)
            assertTrue("Expected root Y in 0..256, got ${root.position.y}", root.position.y in 0f..PrimAlignSolver.DEFAULT_REGION_SIZE_Y)
            assertTrue("Expected root Z in 0..4096, got ${root.position.z}", root.position.z in 0f..PrimAlignSolver.DEFAULT_MAX_REGION_Z)
        }

        // Relative offsets between all roots match the compiled source roots exactly.
        val anchorSource = sourceRoots.first()
        val anchorInserted = insertedRootsBeforeMove.first()
        for (i in 1 until sourceRoots.size) {
            val expectedDx = sourceRoots[i].x - anchorSource.x
            val expectedDy = sourceRoots[i].y - anchorSource.y
            val expectedDz = sourceRoots[i].z - anchorSource.z
            val actualDx = insertedRootsBeforeMove[i].position.x - anchorInserted.position.x
            val actualDy = insertedRootsBeforeMove[i].position.y - anchorInserted.position.y
            val actualDz = insertedRootsBeforeMove[i].position.z - anchorInserted.position.z
            assertEquals(expectedDx, actualDx, 0.001f)
            assertEquals(expectedDy, actualDy, 0.001f)
            assertEquals(expectedDz, actualDz, 0.001f)
        }

        // Applying a gizmo move to all inserted roots preserves exact relative distances with no clamping snap.
        val moveDelta = Vec3(3.5f, -2.25f, 1.5f)
        val beforePositions = insertedRootsBeforeMove.associate { it.localId to it.position }
        val updates = insertedRootsBeforeMove.map { root ->
            GizmoBuildTransformUpdate(
                localId = root.localId,
                position = root.position + moveDelta,
            )
        }
        partitionedState.applyGizmoTransformUpdates(
            updates = updates,
            isFinal = true,
            beforePositions = beforePositions,
        )

        val anchorAfter = partitionedState.scene.get(anchorInserted.localId)!!
        for (i in 1 until insertedRootsBeforeMove.size) {
            val movedRoot = partitionedState.scene.get(insertedRootsBeforeMove[i].localId)!!
            val expectedDx = sourceRoots[i].x - anchorSource.x
            val expectedDy = sourceRoots[i].y - anchorSource.y
            val expectedDz = sourceRoots[i].z - anchorSource.z
            assertEquals(expectedDx, movedRoot.position.x - anchorAfter.position.x, 0.001f)
            assertEquals(expectedDy, movedRoot.position.y - anchorAfter.position.y, 0.001f)
            assertEquals(expectedDz, movedRoot.position.z - anchorAfter.position.z, 0.001f)
        }
    }

    @Test
    fun insertWithCustomTargetOriginClampsSharedTranslationWithoutShiftingRelativeRootOffsets() {
        val state = OfflineBuildStudioState()
        val project = PrimforgeProject(
            manifest = PfsManifest(projectName = "Dual Roots"),
            prims = listOf(
                LocalScenePrim(localId = 1L, name = "Root A", x = -10f, y = -8f, z = 0f, sx = 1f, sy = 1f, sz = 1f),
                LocalScenePrim(localId = 2L, name = "Root B", x = 10f, y = 8f, z = 4f, sx = 1f, sy = 1f, sz = 1f),
            ),
        )

        // Target near the upper-X, lower-Y, lower-Z edge so shared clamping must engage on all axes.
        val result = state.insertPrimforgeProject(
            project = project,
            targetOrigin = Vec3(254f, 2f, 1f),
        )
        assertTrue(result.isSuccess)
        assertEquals(2, result.rootLocalIds.size)

        val rootA = state.scene.get(result.rootLocalIds[0])!!
        val rootB = state.scene.get(result.rootLocalIds[1])!!
        assertEquals(236f, rootA.position.x, 0.001f)
        assertEquals(256f, rootB.position.x, 0.001f)
        assertEquals(0f, rootA.position.y, 0.001f)
        assertEquals(16f, rootB.position.y, 0.001f)
        assertEquals(0f, rootA.position.z, 0.001f)
        assertEquals(4f, rootB.position.z, 0.001f)
        assertEquals(20f, rootB.position.x - rootA.position.x, 0.001f)
        assertEquals(16f, rootB.position.y - rootA.position.y, 0.001f)
        assertEquals(4f, rootB.position.z - rootA.position.z, 0.001f)
    }

    @Test
    fun insertRejectsFloorplanExceedingRegionSpanWithoutMutatingScene() {
        val state = OfflineBuildStudioState()
        val oversizedProject = PrimforgeProject(
            manifest = PfsManifest(projectName = "Oversized Span"),
            prims = listOf(
                LocalScenePrim(localId = 1L, name = "West", x = -140f, y = 0f, z = 0.5f, sx = 1f, sy = 1f, sz = 1f),
                LocalScenePrim(localId = 2L, name = "East", x = 140f, y = 0f, z = 0.5f, sx = 1f, sy = 1f, sz = 1f),
            ),
        )

        val result = state.insertPrimforgeProject(oversizedProject)
        assertFalse(result.isSuccess)
        assertNotNull(result.errorMessage)
        assertTrue(result.insertedLocalIds.isEmpty())
        assertTrue(state.primsSnapshot().isEmpty())
        assertFalse(state.canUndo)
    }

    @Test
    fun insertInitializesDefaultCreationPermissionsWhenSourceInspectInfoIsAbsent() {
        val state = OfflineBuildStudioState()
        val customObjectPerms = CategoryDefaultPermissions(
            nextOwnerModify = false,
            nextOwnerCopy = true,
            nextOwnerTransfer = false,
            shareWithGroup = true,
            allowEveryoneCopy = false,
        )
        state.updateDefaultCreationPermissions(
            DefaultCreationPermissions(objects = customObjectPerms),
        )

        val compiled = FloorplanCompiler.compile(
            FloorplanDocument(
                name = "Perm Studio",
                walls = FloorplanGeometryUtils.createRectangularRoomWalls(8f, 6f),
                slabs = FloorplanSlabOptions(includeFloor = true, includeCeiling = false),
            ),
        )
        val result = state.insertPrimforgeProject(compiled.project)
        assertTrue(result.isSuccess)

        for (localId in result.insertedLocalIds) {
            val info = state.inspectInfoMap[localId]
            assertNotNull("Expected explicit inspectInfoMap entry for $localId", info)
            assertEquals(customObjectPerms.nextOwnerMask, info!!.nextOwnerMask)
            assertEquals(customObjectPerms.groupMask, info.groupMask)
            assertEquals(customObjectPerms.everyoneMask, info.everyoneMask)
            assertEquals(state.scene.get(localId)!!.fullId, info.objectId)
            val expectedName = state.primNameFor(localId)
            if (expectedName != null) {
                assertEquals(expectedName, info.name)
            }
        }

        val _ = state.undo()
        for (localId in result.insertedLocalIds) {
            assertNull(state.inspectInfoMap[localId])
        }

        val _ = state.redo()
        for (localId in result.insertedLocalIds) {
            val restored = state.inspectInfoMap[localId]
            assertNotNull(restored)
            assertEquals(customObjectPerms.nextOwnerMask, restored!!.nextOwnerMask)
        }
    }

    @Test
    fun insertPreservesSourceInspectInfoTaskInventoryAndMaterialsAcrossUndoRedo() {
        val state = OfflineBuildStudioState()
        val scriptItemId = UUID.randomUUID()
        val scriptAssetId = UUID.randomUUID()
        val normalMapId = UUID.randomUUID()
        val sourceInspect = ObjectInspectInfo(
            objectId = UUID(0L, 1L),
            baseMask = InventoryPermissions.PERM_ALL,
            ownerMask = InventoryPermissions.PERM_ALL,
            groupMask = InventoryPermissions.PERM_MOVE,
            everyoneMask = InventoryPermissions.PERM_COPY,
            nextOwnerMask = InventoryPermissions.PERM_MODIFY or InventoryPermissions.PERM_TRANSFER,
            name = "Custom Root Wall",
            description = "Load-bearing facade",
        )
        val sourceTaskItem = TaskInventoryItem(
            itemId = scriptItemId,
            parentId = UUID(0L, 1L),
            assetId = scriptAssetId,
            name = "door_controller.lsl",
            description = "Opens entry door",
            assetType = 10,
            invType = 10,
            ownerMask = InventoryPermissions.PERM_ALL,
            nextOwnerMask = InventoryPermissions.PERM_COPY,
        )
        val sourcePbrOverride = MaterialOverride(
            metallicFactor = 0.75f,
            roughnessFactor = 0.25f,
            doubleSided = true,
        )
        val sourceLegacyMaterial = LegacyMaterial(
            alphaMaskCutoff = 128,
            normMap = normalMapId,
        )

        val project = PrimforgeProject(
            manifest = PfsManifest(projectName = "Rich Metadata Project"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Custom Root Wall",
                    x = -2f,
                    y = -1f,
                    z = 0.5f,
                    sx = 4f,
                    sy = 0.2f,
                    sz = 3f,
                    inspectInfo = sourceInspect,
                    taskInventory = listOf(sourceTaskItem),
                    faceMaterialOverrides = mapOf(0 to sourcePbrOverride),
                    faceLegacyMaterials = mapOf(1 to sourceLegacyMaterial),
                ),
                LocalScenePrim(
                    localId = 2L,
                    parentId = 1L,
                    linkOrder = 1,
                    name = "Trim Child",
                    x = 0f,
                    y = 0.15f,
                    z = 0.5f,
                    sx = 4f,
                    sy = 0.1f,
                    sz = 0.2f,
                ),
            ),
        )

        val result = state.insertPrimforgeProject(project, label = "Insert Rich Metadata")
        assertTrue(result.isSuccess)
        assertEquals(2, result.insertedLocalIds.size)
        val rootId = result.rootLocalIds.single()
        val childId = result.insertedLocalIds.first { it != rootId }
        val rootObj = state.scene.get(rootId)!!

        // Root preserves source inspectInfo (with remapped objectId), taskInventory (with remapped parentId),
        // faceMaterialOverrides, and faceLegacyMaterials.
        val insertedInspect = state.inspectInfoMap[rootId]!!
        assertEquals(rootObj.fullId, insertedInspect.objectId)
        assertEquals("Custom Root Wall", insertedInspect.name)
        assertEquals("Load-bearing facade", insertedInspect.description)
        assertEquals(sourceInspect.nextOwnerMask, insertedInspect.nextOwnerMask)
        assertEquals(sourceInspect.groupMask, insertedInspect.groupMask)
        assertEquals(sourceInspect.everyoneMask, insertedInspect.everyoneMask)

        val insertedInventory = state.taskInventoryFor(rootId)
        assertEquals(1, insertedInventory.size)
        assertEquals(scriptItemId, insertedInventory.single().itemId)
        assertEquals(rootObj.fullId, insertedInventory.single().parentId)
        assertEquals(scriptAssetId, insertedInventory.single().assetId)
        assertEquals("door_controller.lsl", insertedInventory.single().name)

        assertEquals(sourcePbrOverride, state.scene.overridesFor(rootId)?.get(0))
        assertEquals(sourceLegacyMaterial, state.scene.localLegacyMaterialsFor(rootId)?.get(1))

        // Child without source inspectInfo gets default creation permissions.
        val childInspect = state.inspectInfoMap[childId]
        assertNotNull(childInspect)
        assertEquals("Trim Child", childInspect!!.name)

        // Single Undo removes prims and all metadata cleanly.
        assertNotNull(state.undo())
        assertTrue(state.primsSnapshot().isEmpty())
        assertNull(state.inspectInfoMap[rootId])
        assertNull(state.inspectInfoMap[childId])
        assertTrue(state.taskInventoryFor(rootId).isEmpty())
        assertTrue(state.scene.overridesFor(rootId).orEmpty().isEmpty())
        assertTrue(state.scene.localLegacyMaterialsFor(rootId).orEmpty().isEmpty())

        // Single Redo restores prims and all metadata cleanly.
        assertNotNull(state.redo())
        assertEquals(2, state.primsSnapshot().size)
        assertEquals(insertedInspect, state.inspectInfoMap[rootId])
        assertEquals(insertedInventory, state.taskInventoryFor(rootId))
        assertEquals(sourcePbrOverride, state.scene.overridesFor(rootId)?.get(0))
        assertEquals(sourceLegacyMaterial, state.scene.localLegacyMaterialsFor(rootId)?.get(1))
        assertEquals(childInspect, state.inspectInfoMap[childId])
    }
}
