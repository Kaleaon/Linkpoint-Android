package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.scene.AlignAxis
import app.linkpoint.core.scene.AlignEdge
import app.linkpoint.core.scene.AlignMode
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.GeometrySnapKind
import app.linkpoint.core.scene.GeometrySnapTarget
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class OfflineSceneBuildBackendTest {

    @Test
    fun capabilityFlagsReflectOfflineSandboxMode() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)

        assertFalse(backend.isLiveSession)
        assertTrue(backend.canMutate)
        assertFalse(backend.supportsLiveScriptExecution)
        assertFalse(backend.supportsGroupDeed)
        assertFalse(backend.supportsServerLandImpact)
        assertFalse(backend.supportsServerInventory)
        assertNull(backend.selfId)
        assertNull(backend.activeGroupId)
    }

    @Test
    fun shapeEditMutatesLocalSceneAndSupportsUndoRedo() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prim = state.primarySelectedPrim()!!
        val originalParams = prim.params

        val updatedParams = originalParams.copy(
            profileHollow = 0.5f,
            twist = 0.25f,
            taperX = 0.5f,
        )
        assertTrue(backend.updateObjectShape(prim.localId, updatedParams))
        assertEquals(updatedParams, state.scene.get(prim.localId)!!.params)

        assertNotNull(state.undo())
        assertEquals(originalParams, state.scene.get(prim.localId)!!.params)

        assertNotNull(state.redo())
        assertEquals(updatedParams, state.scene.get(prim.localId)!!.params)
    }

    @Test
    fun pbrBaseMaterialAndFaceOverrideMutateLocalSceneAndUndoRedo() = runBlocking {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prim = state.primarySelectedPrim()!!
        val objId = prim.fullId!!
        val materialId = UUID.randomUUID()

        assertTrue(backend.applyBaseMaterial(prim.localId, objId, listOf(0), materialId))
        val afterBase = state.scene.get(prim.localId)!!
        assertEquals(materialId, afterBase.materialIds[0])

        val customMaterial = GltfMaterial(
            baseColor = floatArrayOf(0.8f, 0.2f, 0.1f, 1f),
            metallicFactor = 0.75f,
            roughnessFactor = 0.25f,
        )
        assertTrue(backend.commitFacesMaterialEdit(prim.localId, objId, listOf(0), customMaterial))
        val overrideAfter = state.scene.overridesFor(prim.localId)?.get(0)
        assertNotNull(overrideAfter)
        assertEquals(0.75f, overrideAfter!!.metallicFactor!!, 1e-4f)
        assertEquals(0.25f, overrideAfter.roughnessFactor!!, 1e-4f)

        assertNotNull(state.undo())
        assertNull(state.scene.overridesFor(prim.localId)?.get(0))

        assertNotNull(state.redo())
        assertEquals(0.75f, state.scene.overridesFor(prim.localId)?.get(0)!!.metallicFactor!!, 1e-4f)
    }

    @Test
    fun mediaOnPrimMutatesLocalSceneAndSupportsUndoRedo() = runBlocking {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prim = state.primarySelectedPrim()!!
        val entry = MediaEntry(
            homeUrl = "https://example.org/home",
            currentUrl = "https://example.org/home",
            widthPx = 1024,
            heightPx = 768,
        )

        val result = backend.updateObjectMedia(prim.localId, listOf(0), entry)
        assertTrue(result.isSuccess)
        assertEquals("https://example.org/home", state.scene.get(prim.localId)!!.mediaEntries[0]?.homeUrl)

        assertNotNull(state.undo())
        assertTrue(state.scene.get(prim.localId)!!.mediaEntries.isEmpty())

        assertNotNull(state.redo())
        assertEquals("https://example.org/home", state.scene.get(prim.localId)!!.mediaEntries[0]?.homeUrl)
    }

    @Test
    fun featuresMutationsLightProjectorFlexiPhysicsReflectionProbeAnimeshAndUndoRedo() = runBlocking {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prim = state.primarySelectedPrim()!!

        // Light
        val light = LightParams(
            colorR = 1f,
            colorG = 0.8f,
            colorB = 0.4f,
            intensity = 0.9f,
            radius = 8f,
            falloff = 1.2f,
            cutoff = 0f,
        )
        assertTrue(backend.updateObjectLight(prim.localId, light))
        assertEquals(light, state.scene.get(prim.localId)!!.light)

        // Projector (LightImage)
        val projectorTex = UUID.randomUUID()
        val projector = LightImageParams(texture = projectorTex, fov = 1.5f, focus = 0.5f, ambiance = 0.2f)
        assertTrue(backend.updateObjectLightImage(prim.localId, projector))
        assertEquals(projector, state.scene.get(prim.localId)!!.lightImage)

        // Flexible
        val flexi = FlexibleParams(softness = 3, gravity = 0.5f, drag = 1.5f, wind = 0.4f, tension = 2.0f)
        assertTrue(backend.updateObjectFlexible(prim.localId, flexi))
        assertTrue(state.scene.get(prim.localId)!!.hasFlexible)
        assertEquals(flexi, state.scene.get(prim.localId)!!.flexible)

        // Physics
        val physics = ObjectPhysicsData(
            physicsShapeType = 2,
            density = 1200f,
            friction = 0.4f,
            restitution = 0.7f,
            gravityMultiplier = 0.8f,
        )
        assertTrue(backend.updateObjectPhysics(prim.localId, physics))
        assertEquals(physics, state.scene.get(prim.localId)!!.physicsData)
        assertEquals(physics, backend.requestObjectPhysicsData(prim.fullId!!))

        // Reflection probe
        val probe = ReflectionProbeParams(ambiance = 0.35f, clipDistance = 0.2f, isBox = true, isDynamic = true, isMirror = false)
        assertTrue(backend.updateObjectReflectionProbe(prim.localId, probe))
        assertEquals(probe, state.scene.get(prim.localId)!!.reflectionProbe)

        // Animesh
        assertTrue(backend.updateObjectAnimesh(prim.localId, enabled = true))
        assertTrue(state.scene.get(prim.localId)!!.isAnimesh)

        // Undo animesh, probe, physics, flexi, projector, light in reverse order
        assertNotNull(state.undo())
        assertFalse(state.scene.get(prim.localId)!!.isAnimesh)
        assertNotNull(state.undo())
        assertNull(state.scene.get(prim.localId)!!.reflectionProbe)
        assertNotNull(state.undo())
        assertNull(state.scene.get(prim.localId)!!.physicsData)
        assertNotNull(state.undo())
        assertFalse(state.scene.get(prim.localId)!!.hasFlexible)
        assertNotNull(state.undo())
        assertNull(state.scene.get(prim.localId)!!.lightImage)
        assertNotNull(state.undo())
        assertNull(state.scene.get(prim.localId)!!.light)

        // Redo all 6 back
        repeat(6) { assertNotNull(state.redo()) }
        val finalObj = state.scene.get(prim.localId)!!
        assertEquals(light, finalObj.light)
        assertEquals(projector, finalObj.lightImage)
        assertTrue(finalObj.hasFlexible)
        assertEquals(physics, finalObj.physicsData)
        assertEquals(probe, finalObj.reflectionProbe)
        assertTrue(finalObj.isAnimesh)
    }

    @Test
    fun linkAndUnlinkPreserveWorldTransformsAndSupportUndoRedo() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        assertTrue(backend.rezPrim(PrimPreset.SPHERE))
        val prims = state.primsSnapshot()
        assertEquals(2, prims.size)
        val childId = prims[0].localId
        val rootId = prims[1].localId

        assertTrue(backend.editObjectTransform(childId, position = Vec3(130f, 128f, 25f)))
        assertTrue(backend.editObjectTransform(rootId, position = Vec3(128f, 128f, 25f)))

        // Link: last selected (rootId) becomes root
        assertTrue(backend.linkObjects(listOf(childId, rootId)))
        val linkedChild = state.scene.get(childId)!!
        assertEquals(rootId, linkedChild.parentId)
        assertEquals(2f, linkedChild.position.x, 1e-4f)
        assertEquals(130f, state.scene.worldTransform(linkedChild)!!.first.x, 1e-4f)

        // Unlink restores world coordinates and parentId == 0
        assertTrue(backend.delinkObjects(listOf(childId, rootId)))
        val unlinkedChild = state.scene.get(childId)!!
        assertEquals(0L, unlinkedChild.parentId)
        assertEquals(130f, unlinkedChild.position.x, 1e-4f)

        // Undo unlink -> re-linked
        assertNotNull(state.undo())
        assertEquals(rootId, state.scene.get(childId)!!.parentId)

        // Undo link -> unlinked
        assertNotNull(state.undo())
        assertEquals(0L, state.scene.get(childId)!!.parentId)

        // Redo link -> linked again
        assertNotNull(state.redo())
        assertEquals(rootId, state.scene.get(childId)!!.parentId)
    }

    @Test
    fun planarTextureAlignRoutesThroughSolverAndSupportsUndoRedo() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prims = state.primsSnapshot()
        val sourceId = prims[0].localId
        val targetId = prims[1].localId

        assertTrue(backend.editObjectTransform(sourceId, position = Vec3(128f, 128f, 25f), scale = Vec3(2f, 2f, 2f)))
        assertTrue(backend.editObjectTransform(targetId, position = Vec3(130f, 128f, 25f), scale = Vec3(2f, 2f, 2f)))

        val planarFace = FaceAppearance(
            textureId = UUID(0L, 0L),
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            offsetU = 0f,
            offsetV = 0f,
            texGen = FaceAppearance.TEX_GEN_PLANAR,
        )
        assertTrue(backend.updateObjectTextureEntry(sourceId, TextureEntry(default = planarFace, faces = emptyMap())))
        assertTrue(backend.updateObjectTextureEntry(targetId, TextureEntry(default = planarFace, faces = emptyMap())))
        val targetBefore = state.scene.get(targetId)!!.textures!!

        val alignResult = backend.applyPlanarTextureAlign(
            selectedLocalIds = listOf(sourceId, targetId),
            faceIndex = 0,
            forcePlanarOnTargets = true,
        )
        assertNotNull(alignResult)
        assertTrue(alignResult.updates.isNotEmpty())

        val updated = alignResult.updates.first()
        val updatedId = updated.localId
        val expectedFace = updated.updatedTextureEntry.face(0)
        val alignedFace = state.scene.get(updatedId)!!.textures!!.face(0)
        assertEquals(expectedFace.offsetU, alignedFace.offsetU, 1e-4f)
        assertEquals(expectedFace.offsetV, alignedFace.offsetV, 1e-4f)
        assertEquals(expectedFace.repeatU, alignedFace.repeatU, 1e-4f)
        assertEquals(expectedFace.repeatV, alignedFace.repeatV, 1e-4f)
        assertEquals(FaceAppearance.TEX_GEN_PLANAR, alignedFace.texGen)

        assertNotNull(state.undo())
        val undoneFace = state.scene.get(updatedId)!!.textures!!.face(0)
        assertEquals(targetBefore.face(0).offsetU, undoneFace.offsetU, 1e-4f)
        assertEquals(targetBefore.face(0).offsetV, undoneFace.offsetV, 1e-4f)

        assertNotNull(state.redo())
        val redoneFace = state.scene.get(updatedId)!!.textures!!.face(0)
        assertEquals(expectedFace.offsetU, redoneFace.offsetU, 1e-4f)
        assertEquals(expectedFace.offsetV, redoneFace.offsetV, 1e-4f)
    }

    @Test
    fun alignAndGeometrySnapAlignRouteThroughSolversAndSupportUndoRedo() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prims = state.primsSnapshot()
        val firstId = prims[0].localId
        val secondId = prims[1].localId

        assertTrue(backend.editObjectTransform(firstId, position = Vec3(128f, 128f, 25f), scale = Vec3(1f, 1f, 1f)))
        assertTrue(backend.editObjectTransform(secondId, position = Vec3(132f, 128f, 25f), scale = Vec3(1f, 1f, 1f)))

        val alignResult = backend.applyAlign(
            selectedLocalIds = listOf(firstId, secondId),
            mode = AlignMode.FLUSH,
            axis = AlignAxis.X,
            edge = AlignEdge.MAX,
            anchorToLastRoot = false,
        )
        assertNotNull(alignResult)
        assertEquals(132f, state.scene.get(firstId)!!.position.x, 1e-4f)

        // Geometry snap align: move firstId's face center (132.5, 128, 25) to (135, 128, 25)
        val rootObj = state.scene.get(firstId)!!
        val snapMove = backend.applyGeometrySnapAlign(
            root = rootObj,
            sourceTarget = GeometrySnapTarget(
                kind = GeometrySnapKind.FACE_CENTER,
                position = Vec3(132.5f, 128f, 25f),
                normal = Vec3(1f, 0f, 0f),
            ),
            destinationTarget = GeometrySnapTarget(
                kind = GeometrySnapKind.FACE_CENTER,
                position = Vec3(135f, 128f, 25f),
                normal = Vec3(-1f, 0f, 0f),
            ),
        )
        assertNotNull(snapMove)
        assertEquals(134.5f, state.scene.get(firstId)!!.position.x, 1e-3f)

        assertNotNull(state.undo())
        assertEquals(132f, state.scene.get(firstId)!!.position.x, 1e-3f)

        assertNotNull(state.redo())
        assertEquals(134.5f, state.scene.get(firstId)!!.position.x, 1e-3f)
    }

    @Test
    fun permissionsMetadataAndStagedContentsSupportUndoRedo() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prim = state.primarySelectedPrim()!!

        // Rename
        assertTrue(backend.renameObject(prim.localId, "Workbench", "Draft bench"))
        assertEquals("Workbench", backend.inspectInfoFor(prim.localId)!!.name)
        assertEquals("Draft bench", backend.inspectInfoFor(prim.localId)!!.description)

        // Permissions
        val prevNextOwner = backend.inspectInfoFor(prim.localId)!!.nextOwnerMask
        val newNextOwner = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY
        assertTrue(
            backend.setObjectPermissionMask(
                localId = prim.localId,
                field = ObjectPermissionsLogic.FIELD_NEXT_OWNER,
                newMask = newNextOwner,
                previousMask = prevNextOwner,
            ),
        )
        assertEquals(newNextOwner, backend.inspectInfoFor(prim.localId)!!.nextOwnerMask)

        // Staged contents (create script, create notecard, remove script)
        assertTrue(backend.createTaskScript(prim.localId, "Controller.lsl"))
        assertTrue(backend.createTaskNotecard(prim.localId, "Notes"))
        val items = backend.taskInventoryFor(prim.localId)
        assertEquals(2, items.size)
        val scriptItem = items.first { it.isScript }

        assertTrue(backend.removeTaskInventoryItem(prim.localId, prim.fullId!!, scriptItem.itemId))
        assertEquals(1, backend.taskInventoryFor(prim.localId).size)

        // Undo remove -> 2 items
        assertNotNull(state.undo())
        assertEquals(2, backend.taskInventoryFor(prim.localId).size)

        // Redo remove -> 1 item
        assertNotNull(state.redo())
        assertEquals(1, backend.taskInventoryFor(prim.localId).size)
    }

    @Test
    fun simulatorOnlyOperationsFailGracefullyWithOfflineMessages() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prim = state.primarySelectedPrim()!!
        val objId = prim.fullId!!
        val groupId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        val errors = mutableListOf<String>()

        assertFalse(backend.setObjectGroup(prim.localId, groupId) { errors += it })
        assertFalse(backend.deedObjectToGroup(prim.localId, groupId) { errors += it })
        assertFalse(backend.setScriptRunning(objId, itemId, running = true) { errors += it })
        assertFalse(backend.resetScript(objId, itemId) { errors += it })
        assertFalse(backend.requestTaskInventory(prim.localId) { errors += it })
        assertFalse(
            backend.copyInventoryToTask(
                prim.localId,
                InventoryItem(
                    id = itemId,
                    parentId = UUID.randomUUID(),
                    name = "Test Texture",
                    description = "",
                    assetType = 0,
                    invType = 0,
                    assetId = UUID.randomUUID(),
                ),
            ) { errors += it },
        )

        assertEquals(6, errors.size)
        assertTrue(errors.all { it.isNotBlank() })
    }

    @Test
    fun duplicateLinkedChildSpawnsAtWorldTransformAndClearsParentId() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        assertTrue(backend.rezPrim(PrimPreset.SPHERE))
        val prims = state.primsSnapshot()
        val childId = prims[0].localId
        val rootId = prims[1].localId

        val rootPos = Vec3(120f, 130f, 25f)
        val rootRot = Quat.fromEulerDegrees(Vec3(0f, 0f, 90f))
        val childWorldPos = Vec3(120f, 134f, 25f)
        val childWorldRot = Quat.fromEulerDegrees(Vec3(0f, 0f, 180f))

        assertTrue(backend.editObjectTransform(rootId, position = rootPos, rotation = rootRot))
        assertTrue(backend.editObjectTransform(childId, position = childWorldPos, rotation = childWorldRot))
        assertTrue(backend.linkObjects(listOf(childId, rootId)))

        val linkedChild = state.scene.get(childId)!!
        assertEquals(rootId, linkedChild.parentId)

        assertTrue(backend.duplicateObject(childId))
        val dupId = state.primarySelectedId!!
        assertTrue(dupId != childId && dupId != rootId)
        val dup = state.scene.get(dupId)!!
        assertEquals(0L, dup.parentId)
        assertEquals(childWorldPos.x + 0.5f, dup.position.x, 1e-3f)
        assertEquals(childWorldPos.y, dup.position.y, 1e-3f)
        assertEquals(childWorldPos.z, dup.position.z, 1e-3f)
        val expectedEuler = childWorldRot.toEulerDegrees()
        val actualEuler = dup.rotation.toEulerDegrees()
        assertEquals(expectedEuler.x, actualEuler.x, 0.5f)
        assertEquals(expectedEuler.y, actualEuler.y, 0.5f)
        assertEquals(expectedEuler.z, actualEuler.z, 0.5f)
    }

    @Test
    fun duplicateLinkedChildFallsBackToLocalTransformWhenParentIsMissing() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val orphanId = state.allocateLocalId()
        val orphanRot = Quat.fromEulerDegrees(Vec3(0f, 0f, 45f))
        val orphan = SimObject(
            localId = orphanId,
            fullId = UUID(0L, orphanId),
            parentId = 999_999L,
            position = Vec3(10f, 20f, 30f),
            rotation = orphanRot,
        )
        state.scene.putObject(orphan)

        assertTrue(backend.duplicateObject(orphanId))
        val dup = state.scene.get(state.primarySelectedId!!)!!
        assertEquals(0L, dup.parentId)
        assertEquals(10.5f, dup.position.x, 1e-4f)
        assertEquals(20f, dup.position.y, 1e-4f)
        assertEquals(30f, dup.position.z, 1e-4f)
        assertEquals(orphanRot, dup.rotation)
    }
}
