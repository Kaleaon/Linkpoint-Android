package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.scene.AlignAxis
import app.linkpoint.core.scene.AlignEdge
import app.linkpoint.core.scene.AlignMode
import app.linkpoint.core.scene.BLANK_MATERIAL_ASSET_ID
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.GeometrySnapKind
import app.linkpoint.core.scene.GeometrySnapTarget
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.InMemoryStudioBuildSyncManifestStore
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.LinksetRules
import app.linkpoint.core.scene.LocalScenePrimMapper
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PhysicalMaterial
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.StudioBuildReconcileActionKind
import app.linkpoint.core.scene.StudioPlanRezCoordinator
import app.linkpoint.core.scene.StudioPlanRezOutcome
import app.linkpoint.core.scene.StudioPlanRezSession
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.viewer.world.shared.GizmoBuildTransformUpdate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import kotlin.math.abs

class OfflineSceneBuildBackendTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
    fun sculptEditMutatesLocalSceneSupportsUndoRedoAndProtectsMeshObjects() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prim = state.primarySelectedPrim()!!
        assertNull(prim.sculpt)
        val initialGeoVersion = state.sceneGeometryVersion
        val initialTransformVersion = state.sceneTransformVersion

        val sculptAssetId = UUID.randomUUID()
        val sculpt = SculptInfo(assetId = sculptAssetId, type = 2 or 0x80 or 0x40)
        assertTrue(backend.updateObjectSculpt(prim.localId, sculpt))
        assertEquals(sculpt, state.scene.get(prim.localId)!!.sculpt)
        assertEquals(initialGeoVersion + 1, state.sceneGeometryVersion)
        assertEquals(initialTransformVersion, state.sceneTransformVersion)

        // No-op re-apply of identical SculptInfo does not bump geometry version.
        assertFalse(backend.updateObjectSculpt(prim.localId, sculpt))
        assertEquals(initialGeoVersion + 1, state.sceneGeometryVersion)
        assertEquals(initialTransformVersion, state.sceneTransformVersion)

        // Updating stitch type or invert/mirror flags bumps geometry version without touching transform version.
        val updatedFlagsSculpt = SculptInfo(assetId = sculptAssetId, type = 3 or 0x40)
        assertTrue(backend.updateObjectSculpt(prim.localId, updatedFlagsSculpt))
        assertEquals(updatedFlagsSculpt, state.scene.get(prim.localId)!!.sculpt)
        assertEquals(initialGeoVersion + 2, state.sceneGeometryVersion)
        assertEquals(initialTransformVersion, state.sceneTransformVersion)

        assertNotNull(state.undo())
        assertEquals(sculpt, state.scene.get(prim.localId)!!.sculpt)
        assertEquals(initialGeoVersion + 3, state.sceneGeometryVersion)
        assertEquals(initialTransformVersion, state.sceneTransformVersion)

        assertNotNull(state.redo())
        assertEquals(updatedFlagsSculpt, state.scene.get(prim.localId)!!.sculpt)
        assertEquals(initialGeoVersion + 4, state.sceneGeometryVersion)
        assertEquals(initialTransformVersion, state.sceneTransformVersion)

        // Clearing sculpt resets it to null and bumps geometry version.
        assertTrue(backend.updateObjectSculpt(prim.localId, null))
        assertNull(state.scene.get(prim.localId)!!.sculpt)
        assertEquals(initialGeoVersion + 5, state.sceneGeometryVersion)
        assertEquals(initialTransformVersion, state.sceneTransformVersion)

        // Clearing sculpt again when already null is a no-op and does not bump geometry version.
        assertFalse(backend.updateObjectSculpt(prim.localId, null))
        assertEquals(initialGeoVersion + 5, state.sceneGeometryVersion)
        assertEquals(initialTransformVersion, state.sceneTransformVersion)

        // Mesh payloads and mesh targets are rejected without bumping geometry version.
        assertFalse(backend.updateObjectSculpt(prim.localId, SculptInfo(UUID.randomUUID(), 5)))
        assertEquals(initialGeoVersion + 5, state.sceneGeometryVersion)
        val meshPrim = SimObject(
            localId = 9999L,
            fullId = UUID.randomUUID(),
            sculpt = SculptInfo(UUID.randomUUID(), 5),
        )
        state.scene.putObject(meshPrim)
        assertFalse(backend.updateObjectShape(9999L, prim.params.copy(profileHollow = 0.5f)))
        assertFalse(backend.updateObjectSculpt(9999L, sculpt))
        assertEquals(initialGeoVersion + 5, state.sceneGeometryVersion)
        assertEquals(initialTransformVersion, state.sceneTransformVersion)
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
    fun geometryMutationsIncrementGeometryVersionOnly() = runBlocking {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)

        fun assertGeometryBumpOnly(action: suspend () -> Unit) {
            val prevGeo = state.sceneGeometryVersion
            val prevTransform = state.sceneTransformVersion
            runBlocking { action() }
            assertEquals(prevGeo + 1, state.sceneGeometryVersion)
            assertEquals(prevTransform, state.sceneTransformVersion)
        }

        // rezPrim
        assertGeometryBumpOnly { assertTrue(backend.rezPrim(PrimPreset.BOX)) }
        val firstPrim = state.primarySelectedPrim()!!

        // duplicateObject
        assertGeometryBumpOnly { assertTrue(backend.duplicateObject(firstPrim.localId)) }
        val dupPrim = state.primarySelectedPrim()!!

        // linkObjects and delinkObjects
        assertGeometryBumpOnly { assertTrue(backend.linkObjects(listOf(firstPrim.localId, dupPrim.localId))) }
        assertGeometryBumpOnly { assertTrue(backend.delinkObjects(listOf(firstPrim.localId, dupPrim.localId))) }

        // updateObjectShape
        assertGeometryBumpOnly {
            assertTrue(
                backend.updateObjectShape(
                    firstPrim.localId,
                    firstPrim.params.copy(profileHollow = 0.4f),
                ),
            )
        }

        // updateObjectTextureEntry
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
        assertGeometryBumpOnly {
            assertTrue(
                backend.updateObjectTextureEntry(
                    firstPrim.localId,
                    TextureEntry(default = planarFace, faces = emptyMap()),
                ),
            )
        }
        assertGeometryBumpOnly {
            assertTrue(
                backend.updateObjectTextureEntry(
                    dupPrim.localId,
                    TextureEntry(default = planarFace, faces = emptyMap()),
                ),
            )
        }

        // applyPlanarTextureAlign
        assertTrue(backend.editObjectTransform(firstPrim.localId, position = Vec3(128f, 128f, 25f), scale = Vec3(2f, 2f, 2f)))
        assertTrue(backend.editObjectTransform(dupPrim.localId, position = Vec3(130f, 128f, 25f), scale = Vec3(2f, 2f, 2f)))
        assertGeometryBumpOnly {
            val alignResult = backend.applyPlanarTextureAlign(
                selectedLocalIds = listOf(firstPrim.localId, dupPrim.localId),
                faceIndex = 0,
                forcePlanarOnTargets = true,
            )
            assertTrue(alignResult.updates.isNotEmpty())
        }

        // applyBaseMaterial and commitFacesMaterialEdit
        assertGeometryBumpOnly {
            assertTrue(
                backend.applyBaseMaterial(
                    localId = firstPrim.localId,
                    objectId = firstPrim.fullId!!,
                    faceIndices = listOf(0),
                    materialId = UUID.randomUUID(),
                ),
            )
        }
        assertGeometryBumpOnly {
            assertTrue(
                backend.commitFacesMaterialEdit(
                    localId = firstPrim.localId,
                    objectId = firstPrim.fullId!!,
                    faceIndices = listOf(0),
                    material = GltfMaterial(
                        baseColor = floatArrayOf(0.5f, 0.5f, 0.5f, 1f),
                        metallicFactor = 0.6f,
                        roughnessFactor = 0.3f,
                    ),
                ),
            )
        }

        // updateObjectMedia
        assertGeometryBumpOnly {
            val res = backend.updateObjectMedia(
                localId = firstPrim.localId,
                faceIndices = listOf(0),
                entry = MediaEntry(
                    homeUrl = "https://example.org/media",
                    currentUrl = "https://example.org/media",
                    widthPx = 512,
                    heightPx = 512,
                ),
            )
            assertTrue(res.isSuccess)
        }

        // Visual features: light, lightImage, flexible, reflectionProbe, animesh, flags
        assertGeometryBumpOnly {
            assertTrue(
                backend.updateObjectLight(
                    firstPrim.localId,
                    LightParams(1f, 0.9f, 0.7f, 0.8f, 6f, 1f, 0f),
                ),
            )
        }
        assertGeometryBumpOnly {
            assertTrue(
                backend.updateObjectLightImage(
                    firstPrim.localId,
                    LightImageParams(UUID.randomUUID(), 1.2f, 0.4f, 0.1f),
                ),
            )
        }
        assertGeometryBumpOnly {
            assertTrue(
                backend.updateObjectFlexible(
                    firstPrim.localId,
                    FlexibleParams(2, 0.3f, 1.0f, 0.2f, 1.5f),
                ),
            )
        }
        assertGeometryBumpOnly {
            assertTrue(
                backend.updateObjectReflectionProbe(
                    firstPrim.localId,
                    ReflectionProbeParams(0.25f, 0.1f, isBox = true, isDynamic = false, isMirror = false),
                ),
            )
        }
        assertGeometryBumpOnly {
            assertTrue(backend.updateObjectAnimesh(firstPrim.localId, enabled = true))
        }
        assertGeometryBumpOnly {
            assertTrue(
                backend.updateObjectFlags(
                    localId = firstPrim.localId,
                    usePhysics = true,
                    isTemporary = false,
                    isPhantom = true,
                    castShadows = true,
                ),
            )
        }

        // deleteObject
        assertGeometryBumpOnly { assertTrue(backend.deleteObject(dupPrim.localId)) }
    }

    @Test
    fun transformMutationsIncrementTransformVersionOnly() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prims = state.primsSnapshot()
        val firstId = prims[0].localId
        val secondId = prims[1].localId

        fun assertTransformBumpOnly(action: () -> Unit) {
            val prevGeo = state.sceneGeometryVersion
            val prevTransform = state.sceneTransformVersion
            action()
            assertEquals(prevGeo, state.sceneGeometryVersion)
            assertEquals(prevTransform + 1, state.sceneTransformVersion)
        }

        assertTransformBumpOnly {
            assertTrue(
                backend.editObjectTransform(
                    localId = firstId,
                    position = Vec3(128f, 128f, 25f),
                    scale = Vec3(1f, 1f, 1f),
                ),
            )
        }
        assertTransformBumpOnly {
            assertTrue(
                backend.editObjectTransformsBatch(
                    updates = listOf(
                        BuildTransformUpdate(
                            localId = secondId,
                            position = Vec3(132f, 128f, 25f),
                            scale = Vec3(1f, 1f, 1f),
                        ),
                    ),
                    label = "Batch Move",
                ),
            )
        }
        assertTransformBumpOnly {
            val alignResult = backend.applyAlign(
                selectedLocalIds = listOf(firstId, secondId),
                mode = AlignMode.FLUSH,
                axis = AlignAxis.X,
                edge = AlignEdge.MAX,
                anchorToLastRoot = false,
            )
            assertTrue(alignResult.moves.isNotEmpty())
        }
        assertTransformBumpOnly {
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
        }
    }

    @Test
    fun metadataAndContentsMutationsLeaveDirtyVersionsUnchanged() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prim = state.primarySelectedPrim()!!

        fun assertRevisionOnlyBump(action: () -> Unit) {
            val prevRev = state.revision
            val prevGeo = state.sceneGeometryVersion
            val prevTransform = state.sceneTransformVersion
            action()
            assertEquals(prevRev + 1L, state.revision)
            assertEquals(prevGeo, state.sceneGeometryVersion)
            assertEquals(prevTransform, state.sceneTransformVersion)
        }

        assertRevisionOnlyBump {
            assertTrue(backend.renameObject(prim.localId, "Desk", "Oak desk"))
        }
        assertRevisionOnlyBump {
            assertTrue(backend.updateObjectSale(prim.localId, saleType = 2, salePrice = 150))
        }
        assertRevisionOnlyBump {
            val prevMask = backend.inspectInfoFor(prim.localId)!!.nextOwnerMask
            assertTrue(
                backend.setObjectPermissionMask(
                    localId = prim.localId,
                    field = ObjectPermissionsLogic.FIELD_NEXT_OWNER,
                    newMask = ObjectPermissionsLogic.PERM_COPY,
                    previousMask = prevMask,
                ),
            )
        }
        assertRevisionOnlyBump {
            assertTrue(backend.createTaskScript(prim.localId, "Main.lsl"))
        }
        assertRevisionOnlyBump {
            assertTrue(backend.createTaskNotecard(prim.localId, "Readme"))
        }
        val scriptId = backend.taskInventoryFor(prim.localId).first { it.isScript }.itemId
        assertRevisionOnlyBump {
            assertTrue(backend.removeTaskInventoryItem(prim.localId, prim.fullId!!, scriptId))
        }
        assertRevisionOnlyBump {
            assertTrue(backend.updateObjectClickAction(prim.localId, clickAction = 4))
        }
        assertRevisionOnlyBump {
            assertTrue(backend.updateObjectMaterial(prim.localId, material = 0xF0 or PhysicalMaterial.PLASTIC))
        }
        assertEquals(PhysicalMaterial.PLASTIC, state.scene.get(prim.localId)?.physicalMaterial)
        assertNotNull(state.undo())
        assertEquals(PhysicalMaterial.WOOD, state.scene.get(prim.localId)?.physicalMaterial)
        assertRevisionOnlyBump {
            assertTrue(
                backend.updateObjectPhysics(
                    prim.localId,
                    ObjectPhysicsData(physicsShapeType = 2, density = 1100f),
                ),
            )
        }
    }

    @Test
    fun deleteObjectPrunesMetadataAndContentsAndRestoresOnUndo() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prim = state.primarySelectedPrim()!!
        assertTrue(backend.renameObject(prim.localId, "Crate", "Storage"))
        assertTrue(backend.createTaskScript(prim.localId, "Inventory.lsl"))

        assertTrue(backend.deleteObject(prim.localId))
        assertNull(state.scene.get(prim.localId))
        assertNull(state.inspectInfoFor(prim.localId))
        assertTrue(state.taskInventoryFor(prim.localId).isEmpty())

        assertNotNull(state.undo())
        assertNotNull(state.scene.get(prim.localId))
        assertEquals("Crate", state.inspectInfoFor(prim.localId)!!.name)
        assertEquals(1, state.taskInventoryFor(prim.localId).size)

        assertNotNull(state.redo())
        assertNull(state.scene.get(prim.localId))
        assertTrue(state.taskInventoryFor(prim.localId).isEmpty())
    }

    @Test
    fun gizmoDragAfterCreateDuplicateAndShapeEditPreservesPriorEditsOnUndo() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)

        // 1) rezPrim -> gizmo rotate & scale drag (live then final) -> undo restores pre-drag transform
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val rezzed = state.primarySelectedPrim()!!
        val preDragPos = rezzed.position
        val preDragRot = rezzed.rotation
        val preDragScale = rezzed.scale
        val midRot = Quat.fromEulerDegrees(Vec3(0f, 0f, 30f))
        val finalRot = Quat.fromEulerDegrees(Vec3(0f, 0f, 60f))
        val finalScale = Vec3(1.5f, 1.5f, 1.5f)

        state.applyGizmoTransformUpdates(
            updates = listOf(
                GizmoBuildTransformUpdate(
                    localId = rezzed.localId,
                    rotation = midRot,
                    scale = Vec3(1.0f, 1.0f, 1.0f),
                ),
            ),
            isFinal = false,
            beforePositions = mapOf(rezzed.localId to preDragPos),
        )
        state.applyGizmoTransformUpdates(
            updates = listOf(
                GizmoBuildTransformUpdate(
                    localId = rezzed.localId,
                    rotation = finalRot,
                    scale = finalScale,
                ),
            ),
            isFinal = true,
            beforePositions = mapOf(rezzed.localId to preDragPos),
        )
        assertEquals(finalRot, state.scene.get(rezzed.localId)!!.rotation)
        assertEquals(finalScale, state.scene.get(rezzed.localId)!!.scale)

        assertNotNull(state.undo())
        val afterUndoRezDrag = state.scene.get(rezzed.localId)!!
        assertEquals(preDragPos, afterUndoRezDrag.position)
        assertEquals(preDragRot, afterUndoRezDrag.rotation)
        assertEquals(preDragScale, afterUndoRezDrag.scale)

        // 2) updateObjectShape -> gizmo position drag -> undo restores only drag, preserving shape edit
        val editedParams = afterUndoRezDrag.params.copy(profileHollow = 0.6f, twist = 0.3f)
        assertTrue(backend.updateObjectShape(rezzed.localId, editedParams))
        val movedPos = Vec3(preDragPos.x + 3f, preDragPos.y + 1f, preDragPos.z)
        state.applyGizmoTransformUpdates(
            updates = listOf(
                GizmoBuildTransformUpdate(
                    localId = rezzed.localId,
                    position = Vec3(preDragPos.x + 1.5f, preDragPos.y, preDragPos.z),
                ),
            ),
            isFinal = false,
            beforePositions = mapOf(rezzed.localId to preDragPos),
        )
        state.applyGizmoTransformUpdates(
            updates = listOf(
                GizmoBuildTransformUpdate(
                    localId = rezzed.localId,
                    position = movedPos,
                ),
            ),
            isFinal = true,
            beforePositions = mapOf(rezzed.localId to preDragPos),
        )
        assertEquals(movedPos, state.scene.get(rezzed.localId)!!.position)

        assertNotNull(state.undo())
        val afterUndoShapeDrag = state.scene.get(rezzed.localId)!!
        assertEquals(preDragPos, afterUndoShapeDrag.position)
        assertEquals(editedParams, afterUndoShapeDrag.params)

        // 3) duplicateObject -> gizmo rotate drag -> undo restores pre-drag rotation and keeps duplicate
        assertTrue(backend.duplicateObject(rezzed.localId))
        val duplicate = state.primarySelectedPrim()!!
        val dupOrigRot = duplicate.rotation
        val dupFinalRot = Quat.fromEulerDegrees(Vec3(0f, 45f, 0f))
        state.applyGizmoTransformUpdates(
            updates = listOf(
                GizmoBuildTransformUpdate(
                    localId = duplicate.localId,
                    rotation = Quat.fromEulerDegrees(Vec3(0f, 20f, 0f)),
                ),
            ),
            isFinal = false,
            beforePositions = mapOf(duplicate.localId to duplicate.position),
        )
        state.applyGizmoTransformUpdates(
            updates = listOf(
                GizmoBuildTransformUpdate(
                    localId = duplicate.localId,
                    rotation = dupFinalRot,
                ),
            ),
            isFinal = true,
            beforePositions = mapOf(duplicate.localId to duplicate.position),
        )
        assertEquals(dupFinalRot, state.scene.get(duplicate.localId)!!.rotation)

        assertNotNull(state.undo())
        val afterUndoDupDrag = state.scene.get(duplicate.localId)!!
        assertEquals(dupOrigRot, afterUndoDupDrag.rotation)
        assertEquals(editedParams, afterUndoDupDrag.params)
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

    @Test
    fun linkingTwoExistingLinksetsFlattensToRootPreservesWorldTransformsAndSupportsUndoRedo() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        repeat(4) { assertTrue(backend.rezPrim(PrimPreset.BOX)) }
        val prims = state.primsSnapshot()
        val c1Id = prims[0].localId
        val r1Id = prims[1].localId
        val c2Id = prims[2].localId
        val r2Id = prims[3].localId

        val r1WorldPos = Vec3(120f, 128f, 25f)
        val r1WorldRot = Quat.fromEulerDegrees(Vec3(0f, 0f, 90f))
        val c1WorldPos = Vec3(120f, 131f, 26f)
        val c1WorldRot = Quat.fromEulerDegrees(Vec3(0f, 0f, 180f))
        val r2WorldPos = Vec3(130f, 128f, 25f)
        val r2WorldRot = Quat.fromEulerDegrees(Vec3(0f, 0f, 45f))
        val c2WorldPos = Vec3(132f, 130f, 27f)
        val c2WorldRot = Quat.fromEulerDegrees(Vec3(15f, 0f, 90f))

        assertTrue(backend.editObjectTransform(r1Id, position = r1WorldPos, rotation = r1WorldRot))
        assertTrue(backend.editObjectTransform(c1Id, position = c1WorldPos, rotation = c1WorldRot))
        assertTrue(backend.editObjectTransform(r2Id, position = r2WorldPos, rotation = r2WorldRot))
        assertTrue(backend.editObjectTransform(c2Id, position = c2WorldPos, rotation = c2WorldRot))

        // Build two independent linksets: R1 <- C1 and R2 <- C2.
        assertTrue(backend.linkObjects(listOf(c1Id, r1Id)))
        assertTrue(backend.linkObjects(listOf(c2Id, r2Id)))

        val c1BeforeMerge = state.scene.get(c1Id)!!
        val r1BeforeMerge = state.scene.get(r1Id)!!
        val c2BeforeMerge = state.scene.get(c2Id)!!
        val r2BeforeMerge = state.scene.get(r2Id)!!
        assertEquals(r1Id, c1BeforeMerge.parentId)
        assertEquals(r2Id, c2BeforeMerge.parentId)

        // Merge linkset R1 into R2 (R2 is last selected -> becomes root).
        assertTrue(backend.linkObjects(listOf(r1Id, r2Id)))

        // Every non-root prim must be flattened directly to parentId = r2Id.
        assertEquals(0L, state.scene.get(r2Id)!!.parentId)
        assertEquals(r2Id, state.scene.get(r1Id)!!.parentId)
        assertEquals(r2Id, state.scene.get(c1Id)!!.parentId)
        assertEquals(r2Id, state.scene.get(c2Id)!!.parentId)

        // Every prim's world position and rotation must remain exact.
        assertWorldTransformApprox(state, r1Id, r1WorldPos, r1WorldRot)
        assertWorldTransformApprox(state, c1Id, c1WorldPos, c1WorldRot)
        assertWorldTransformApprox(state, r2Id, r2WorldPos, r2WorldRot)
        assertWorldTransformApprox(state, c2Id, c2WorldPos, c2WorldRot)

        // Single undo restores previous parentId, local position, and local rotation for all 4 prims.
        assertNotNull(state.undo())
        assertEquals(r1BeforeMerge.parentId, state.scene.get(r1Id)!!.parentId)
        assertEquals(r1BeforeMerge.position, state.scene.get(r1Id)!!.position)
        assertEquals(r1BeforeMerge.rotation, state.scene.get(r1Id)!!.rotation)
        assertEquals(c1BeforeMerge.parentId, state.scene.get(c1Id)!!.parentId)
        assertEquals(c1BeforeMerge.position, state.scene.get(c1Id)!!.position)
        assertEquals(c1BeforeMerge.rotation, state.scene.get(c1Id)!!.rotation)
        assertEquals(c2BeforeMerge.parentId, state.scene.get(c2Id)!!.parentId)
        assertEquals(r2BeforeMerge.parentId, state.scene.get(r2Id)!!.parentId)

        // Redo re-applies the flattened linkset cleanly.
        assertNotNull(state.redo())
        assertEquals(r2Id, state.scene.get(r1Id)!!.parentId)
        assertEquals(r2Id, state.scene.get(c1Id)!!.parentId)
        assertEquals(r2Id, state.scene.get(c2Id)!!.parentId)
        assertWorldTransformApprox(state, c1Id, c1WorldPos, c1WorldRot)
    }

    @Test
    fun deleteAndDelinkTraverseNestedGrandchildrenWithoutLeavingOrphans() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)

        // Simulate a legacy nested .pfs chain: R2 (0) <- R1 (R2) <- C1 (R1), plus unrelated prim U.
        val r2Id = state.allocateLocalId()
        val r1Id = state.allocateLocalId()
        val c1Id = state.allocateLocalId()
        val uId = state.allocateLocalId()
        state.scene.putObject(
            SimObject(localId = r2Id, fullId = UUID(0L, r2Id), parentId = 0L, position = Vec3(128f, 128f, 25f)),
        )
        state.scene.putObject(
            SimObject(localId = r1Id, fullId = UUID(0L, r1Id), parentId = r2Id, position = Vec3(2f, 0f, 0f)),
        )
        state.scene.putObject(
            SimObject(localId = c1Id, fullId = UUID(0L, c1Id), parentId = r1Id, position = Vec3(0f, 3f, 1f)),
        )
        state.scene.putObject(
            SimObject(localId = uId, fullId = UUID(0L, uId), parentId = 0L, position = Vec3(140f, 128f, 25f)),
        )

        // Unlinking root R2 must detach BOTH R1 and nested grandchild C1 with preserved world transforms.
        assertTrue(backend.delinkObjects(listOf(r2Id)))
        val unlinkedR1 = state.scene.get(r1Id)!!
        val unlinkedC1 = state.scene.get(c1Id)!!
        assertEquals(0L, unlinkedR1.parentId)
        assertEquals(0L, unlinkedC1.parentId)
        assertEquals(130f, unlinkedR1.position.x, 1e-4f)
        assertEquals(130f, unlinkedC1.position.x, 1e-4f)
        assertEquals(131f, unlinkedC1.position.y, 1e-4f)
        assertEquals(26f, unlinkedC1.position.z, 1e-4f)
        assertTrue(state.scene.snapshot().none { it.parentId != 0L && state.scene.get(it.parentId) == null })

        // Undo unlink restores the nested chain, then deleteObject(r2Id) removes R2, R1, and C1 leaving only U.
        assertNotNull(state.undo())
        assertEquals(r1Id, state.scene.get(c1Id)!!.parentId)

        assertTrue(backend.deleteObject(r2Id))
        val remainingIds = state.scene.snapshot().map { it.localId }.toSet()
        assertEquals(setOf(uId), remainingIds)
        assertTrue(state.scene.snapshot().none { it.parentId != 0L && state.scene.get(it.parentId) == null })
    }

    @Test
    fun linkObjectsRejectsOver255PrimsAndOver54mSpanWithoutMutatingScene() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)

        // 1. Reject > 54 m span.
        val rootId = state.allocateLocalId()
        val farId = state.allocateLocalId()
        state.scene.putObject(
            SimObject(localId = rootId, fullId = UUID(0L, rootId), parentId = 0L, position = Vec3(100f, 128f, 25f)),
        )
        state.scene.putObject(
            SimObject(localId = farId, fullId = UUID(0L, farId), parentId = 0L, position = Vec3(160f, 128f, 25f)),
        )
        var distanceError: String? = null
        val linkedFar = backend.linkObjects(listOf(farId, rootId)) { distanceError = it }
        assertFalse(linkedFar)
        assertNotNull(distanceError)
        assertTrue("Expected 54 m error message, got: $distanceError", distanceError!!.contains("54"))
        assertEquals(0L, state.scene.get(farId)!!.parentId)
        assertEquals(0L, state.scene.get(rootId)!!.parentId)

        // 2. Reject > 255 combined prims when merging two existing linksets (150 + 106 = 256).
        val limitState = OfflineBuildStudioState()
        val limitBackend = OfflineSceneBuildBackend(limitState)
        val rootA = limitState.allocateLocalId()
        limitState.scene.putObject(
            SimObject(localId = rootA, fullId = UUID(0L, rootA), parentId = 0L, position = Vec3(128f, 128f, 25f)),
        )
        repeat(149) {
            val id = limitState.allocateLocalId()
            limitState.scene.putObject(
                SimObject(localId = id, fullId = UUID(0L, id), parentId = rootA, position = Vec3(1f, 0f, 0f)),
            )
        }
        val rootB = limitState.allocateLocalId()
        limitState.scene.putObject(
            SimObject(localId = rootB, fullId = UUID(0L, rootB), parentId = 0L, position = Vec3(130f, 128f, 25f)),
        )
        repeat(105) {
            val id = limitState.allocateLocalId()
            limitState.scene.putObject(
                SimObject(localId = id, fullId = UUID(0L, id), parentId = rootB, position = Vec3(1f, 0f, 0f)),
            )
        }
        val beforeSnapshot = limitState.scene.snapshot().associateBy { it.localId }
        var countError: String? = null
        val linkedTooMany = limitBackend.linkObjects(listOf(rootA, rootB)) { countError = it }
        assertFalse(linkedTooMany)
        assertNotNull(countError)
        assertTrue("Expected 255 prim limit error, got: $countError", countError!!.contains("255"))
        assertEquals(beforeSnapshot, limitState.scene.snapshot().associateBy { it.localId })
    }

    private fun assertWorldTransformApprox(
        state: OfflineBuildStudioState,
        localId: Long,
        expectedPos: Vec3,
        expectedRot: Quat,
    ) {
        val obj = state.scene.get(localId)!!
        val (worldPos, worldRot) = state.scene.worldTransform(obj)!!
        assertEquals(expectedPos.x, worldPos.x, 1e-3f)
        assertEquals(expectedPos.y, worldPos.y, 1e-3f)
        assertEquals(expectedPos.z, worldPos.z, 1e-3f)
        val dot = kotlin.math.abs(
            expectedRot.x * worldRot.x +
                expectedRot.y * worldRot.y +
                expectedRot.z * worldRot.z +
                expectedRot.w * worldRot.w,
        )
        assertTrue("Expected rotation $expectedRot, got $worldRot (dot=$dot)", dot > 0.999f)
    }

    @Test
    fun linkedRotatedPrimsSyncViaLocalScenePrimMapperAndCoordinatorWithExactWorldTransformsAndZeroDrift() = runTest {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        assertTrue(backend.rezPrim(PrimPreset.CYLINDER))
        val prims = state.primsSnapshot()
        val childId = prims[0].localId
        val rootId = prims[1].localId

        val rootWorldPos = Vec3(128f, 128f, 25f)
        val rootWorldRot = Quat.fromEulerDegrees(Vec3(0f, 0f, 90f))
        val childWorldPos = Vec3(128f, 132f, 27f)
        val childWorldRot = Quat.fromEulerDegrees(Vec3(0f, 0f, 135f))

        assertTrue(backend.editObjectTransform(rootId, position = rootWorldPos, rotation = rootWorldRot))
        assertTrue(backend.editObjectTransform(childId, position = childWorldPos, rotation = childWorldRot))
        assertTrue(backend.linkObjects(listOf(childId, rootId)))

        val offlineRoot = state.scene.get(rootId)!!
        val offlineChild = state.scene.get(childId)!!
        assertEquals(rootId, offlineChild.parentId)

        val mappedPrims = listOf(offlineRoot, offlineChild).mapIndexed { idx, obj ->
            LocalScenePrimMapper.toLocalScenePrim(obj = obj, linkOrder = idx)
        }
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-offline-e2e", projectName = "Offline Linked Build"),
            prims = mappedPrims,
        )

        val session = FakeEndToEndSyncSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_offline_e2e",
        )

        val anchor = Vec3(100f, 110f, 30f)
        val outcome = coordinator.rezOrReconcileProject(
            project = project,
            anchorOverride = anchor,
            relativeToRoot = true,
        )
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertTrue(completed.linked)
        assertEquals(2, completed.rezzedCount)

        val manifest = coordinator.loadManifest(project)!!
        val liveRoot = session.scene.get(manifest.prims[rootId]!!.lastGridLocalId!!)!!
        val liveChild = session.scene.get(manifest.prims[childId]!!.lastGridLocalId!!)!!
        assertEquals(liveRoot.localId, liveChild.parentId)

        val (liveRootPos, liveRootRot) = session.scene.worldTransform(liveRoot)!!
        val (liveChildPos, liveChildRot) = session.scene.worldTransform(liveChild)!!
        val expectedChildPos = anchor + (childWorldPos - rootWorldPos)
        assertEquals(anchor.x, liveRootPos.x, 1e-3f)
        assertEquals(anchor.y, liveRootPos.y, 1e-3f)
        assertEquals(anchor.z, liveRootPos.z, 1e-3f)
        assertTrue(abs(rootWorldRot.normalized().dot(liveRootRot.normalized())) >= 1f - 1e-3f)
        assertEquals(expectedChildPos.x, liveChildPos.x, 1e-3f)
        assertEquals(expectedChildPos.y, liveChildPos.y, 1e-3f)
        assertEquals(expectedChildPos.z, liveChildPos.z, 1e-3f)
        assertTrue(abs(childWorldRot.normalized().dot(liveChildRot.normalized())) >= 1f - 1e-3f)

        val replan = coordinator.planReconciliation(
            project = project,
            anchorOverride = anchor,
            relativeToRoot = true,
        )!!
        assertEquals(
            listOf(StudioBuildReconcileActionKind.SKIP_UNCHANGED, StudioBuildReconcileActionKind.SKIP_UNCHANGED),
            replan.items.map { it.kind },
        )
    }

    private class FakeEndToEndSyncSession : StudioPlanRezSession {
        private val ownerId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        override val state = MutableStateFlow(ConnectionState.CONNECTED)
        override val parcel = MutableStateFlow<ParcelInfo?>(
            ParcelInfo(
                localId = 1,
                name = "Sandbox",
                description = "",
                areaSqm = 1024,
                ownerId = ownerId,
                maxPrims = 200,
                totalPrims = 10,
                musicUrl = "",
                mediaUrl = "",
                parcelFlags = ParcelFlags.CREATE_OBJECTS,
            ),
        )
        override val region = MutableStateFlow<RegionInfo?>(
            RegionInfo(name = "Sandbox", access = 0, handle = 987654L),
        )
        override val agentPosition = MutableStateFlow<Vec3?>(Vec3(128f, 128f, 25f))
        override val selfId: UUID = ownerId
        override val activeGroupId = MutableStateFlow<UUID?>(null)
        override val groups = MutableStateFlow<List<GroupInfo>>(emptyList())
        override val rlvaAllowsRez: Boolean = true
        override val localTextures = LocalTextureRegistry()
        override val scene = SceneStore()
        override val objectProperties = MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>(emptyMap())

        private var nextLocalId = 7001L

        override suspend fun requestTextureUploadQuote(name: String, description: String): AssetUploadQuote = throw UnsupportedOperationException("No texture uploads expected")

        override suspend fun uploadTexture(
            name: String,
            imageBytes: ByteArray,
            description: String,
            quote: AssetUploadQuote?,
        ): UploadedAssetResult = throw UnsupportedOperationException("No texture uploads expected")

        override suspend fun requestMaterialUploadQuote(name: String, description: String): AssetUploadQuote = throw UnsupportedOperationException("No material uploads expected")

        override suspend fun uploadMaterialAsset(
            name: String,
            gltfMaterialBytes: ByteArray,
            description: String,
            quote: AssetUploadQuote?,
        ): UploadedAssetResult = throw UnsupportedOperationException("No material uploads expected")

        override fun rezPrim(preset: PrimPreset, addFlags: Long): Vec3 {
            val assigned = nextLocalId++
            val target = agentPosition.value ?: Vec3(128f, 128f, 25f)
            scene.putObject(
                SimObject(
                    localId = assigned,
                    fullId = UUID(0x5555, assigned),
                    parentId = 0L,
                    position = target,
                    rotation = Quat.IDENTITY,
                    scale = Vec3(0.5f, 0.5f, 0.5f),
                    updateFlags = addFlags,
                    params = PrimParams(pathCurve = preset.pathCurve, profileCurve = preset.profileCurve),
                ),
            )
            return target
        }

        override fun inspectObject(localId: Long) {}
        override fun deselectObject(localId: Long) {}

        override fun updateObjectShape(localId: Long, params: PrimParams) {
            scene.updateObjectLocal(localId) { it.copy(params = params) }
        }

        override fun editObjectTransform(localId: Long, position: Vec3?, rotationXyz: Vec3?, scale: Vec3?) {
            scene.updateObjectLocal(localId) { obj ->
                obj.copy(
                    position = position ?: obj.position,
                    rotation = rotationXyz?.let { Quat.fromPacked(it.x, it.y, it.z) } ?: obj.rotation,
                    scale = scale ?: obj.scale,
                )
            }
        }

        override fun renameObject(localId: Long, name: String, description: String) {}

        override fun updateObjectFlags(
            localId: Long,
            usePhysics: Boolean,
            isTemporary: Boolean,
            isPhantom: Boolean,
            castShadows: Boolean,
        ) {
            scene.updateObjectLocal(localId) { obj ->
                var flags = obj.updateFlags
                flags = if (usePhysics) (flags or 0x00000001L) else (flags and 0x00000001L.inv())
                flags = if (isTemporary) (flags or 0x00000010L) else (flags and 0x00000010L.inv())
                flags = if (isPhantom) (flags or 0x00000400L) else (flags and 0x00000400L.inv())
                flags = if (castShadows) (flags or 0x00800000L) else (flags and 0x00800000L.inv())
                obj.copy(updateFlags = flags)
            }
        }

        override fun updateObjectLight(localId: Long, params: LightParams?) {}
        override fun updateObjectLightImage(localId: Long, params: LightImageParams?) {}
        override fun updateObjectFlexible(localId: Long, params: FlexibleParams?) {}
        override fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry) {}
        override fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData) {}
        override fun updateObjectReflectionProbe(localId: Long, params: ReflectionProbeParams?) {}
        override fun updateObjectAnimesh(localId: Long, enabled: Boolean) {}
        override fun updateObjectClickAction(localId: Long, clickAction: Int) {}
        override fun queueFaceMaterialApply(objectId: UUID, side: Int, assetId: UUID): Boolean = false
        override suspend fun flushMaterialUpdates(): Boolean = true

        override fun linkObjects(localIds: List<Long>) {
            if (localIds.size < 2) return
            val rootId = localIds.first()
            val root = scene.get(rootId) ?: return
            val (rootPos, rootRot) = scene.worldTransform(root) ?: (root.position to root.rotation)
            val rootRotInv = rootRot.normalized().inverse()
            for (childId in localIds.drop(1)) {
                val child = scene.get(childId) ?: continue
                val (childPos, childRot) = scene.worldTransform(child) ?: (child.position to child.rotation)
                val localPos = rootRotInv.rotate(childPos - rootPos)
                val localRot = (rootRotInv * childRot.normalized()).normalized()
                scene.updateObjectLocal(childId) {
                    it.copy(parentId = rootId, position = localPos, rotation = localRot)
                }
            }
        }

        override fun delinkObjects(localIds: List<Long>) {}
        override fun deleteObject(localId: Long) {}
    }

    @Test
    fun lockedRootAndChildRejectAllSceneMutationsWhileAllowingDuplicateAndUnlock() = runTest {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val child = state.createPrim(position = Vec3(102f, 100f, 25f), scale = Vec3(1f, 1f, 1f))
        val root = state.createPrim(position = Vec3(100f, 100f, 25f), scale = Vec3(1f, 1f, 1f))
        val unlockedPeer = state.createPrim(position = Vec3(104f, 100f, 25f), scale = Vec3(1f, 1f, 1f))
        assertTrue(backend.linkObjects(listOf(child.localId, root.localId)) {})
        // Seed a task inventory item on child before locking root so removeTaskInventoryItem is testable.
        assertTrue(backend.createTaskScript(child.localId, "GuardScript"))
        val seededItem = state.taskInventoryFor(child.localId).single()
        // Set planar texGen on root and peer so applyPlanarTextureAlign would otherwise produce an update.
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
        val planarEntry = TextureEntry(
            default = planarFace,
            faces = emptyMap(),
        )
        assertTrue(backend.updateObjectTextureEntry(root.localId, planarEntry))
        assertTrue(backend.updateObjectTextureEntry(unlockedPeer.localId, planarEntry))

        val lockedOwnerMask = ObjectPermissionsLogic.computeLockOwnerMask(
            ownerMask = app.linkpoint.core.model.InventoryPermissions.PERM_ALL,
            baseMask = app.linkpoint.core.model.InventoryPermissions.PERM_ALL,
            locked = true,
        )
        assertTrue(
            backend.setObjectPermissionMask(
                localId = root.localId,
                field = ObjectPermissionsLogic.FIELD_OWNER,
                newMask = lockedOwnerMask,
                previousMask = app.linkpoint.core.model.InventoryPermissions.PERM_ALL,
            ),
        )

        assertTrue(backend.isObjectLocked(root.localId))
        assertTrue(backend.isObjectLocked(child.localId))
        assertFalse(backend.isObjectLocked(unlockedPeer.localId))
        assertFalse(backend.isObjectMovable(state.scene.get(root.localId)!!))
        assertFalse(backend.isObjectMovable(state.scene.get(child.localId)!!))
        assertTrue(backend.isObjectMovable(state.scene.get(unlockedPeer.localId)!!))

        val rootBefore = state.scene.get(root.localId)!!
        val childBefore = state.scene.get(child.localId)!!
        val historyBefore = state.nextUndoEntry?.id

        suspend fun expectLockedReject(block: suspend ((String) -> Unit) -> Boolean) {
            var errorMessage: String? = null
            assertFalse(block { errorMessage = it })
            assertEquals(OfflineSceneBuildBackend.OFFLINE_LOCKED_OBJECT_MESSAGE, errorMessage)
        }

        // Verify every mutation method rejects locked root and inherited locked child.
        for (targetId in listOf(root.localId, child.localId)) {
            val targetObj = state.scene.get(targetId)!!
            val targetUuid = targetObj.fullId!!
            expectLockedReject { backend.deleteObject(targetId, onError = it) }
            expectLockedReject { backend.linkObjects(listOf(unlockedPeer.localId, targetId), onError = it) }
            expectLockedReject { backend.delinkObjects(listOf(root.localId, child.localId), onError = it) }
            expectLockedReject { backend.editObjectTransform(targetId, position = Vec3(120f, 100f, 25f), onError = it) }
            expectLockedReject {
                backend.editObjectTransformsBatch(
                    listOf(BuildTransformUpdate(localId = targetId, position = Vec3(120f, 100f, 25f))),
                    onError = it,
                )
            }
            expectLockedReject { backend.updateObjectShape(targetId, targetObj.params.copy(profileHollow = 0.5f), onError = it) }
            expectLockedReject { backend.updateObjectSculpt(targetId, SculptInfo(UUID.randomUUID(), 2), onError = it) }
            expectLockedReject {
                backend.updateObjectTextureEntry(
                    targetId,
                    TextureEntry(default = planarFace.copy(glow = 0.5f), faces = emptyMap()),
                    onError = it,
                )
            }
            expectLockedReject {
                backend.commitLegacyMaterialEdit(
                    localId = targetId,
                    faceIndices = listOf(0),
                    material = app.linkpoint.core.scene.LegacyMaterial(),
                    onError = it,
                )
            }
            expectLockedReject {
                backend.applyBaseMaterial(
                    localId = targetId,
                    objectId = targetUuid,
                    faceIndices = listOf(0),
                    materialId = UUID.randomUUID(),
                    onError = it,
                )
            }
            expectLockedReject {
                backend.commitFacesMaterialEdit(
                    localId = targetId,
                    objectId = targetUuid,
                    faceIndices = listOf(0),
                    material = GltfMaterial(metallicFactor = 0.9f),
                    onError = it,
                )
            }
            var mediaError: String? = null
            val mediaResult = backend.updateObjectMedia(
                localId = targetId,
                faceIndices = listOf(0),
                entry = MediaEntry(homeUrl = "https://example.org", currentUrl = "https://example.org"),
                onError = { mediaError = it },
            )
            assertTrue(mediaResult.isFailure)
            assertEquals(OfflineSceneBuildBackend.OFFLINE_LOCKED_OBJECT_MESSAGE, mediaError)

            expectLockedReject { backend.updateObjectLight(targetId, LightParams(1f, 0.9f, 0.7f, 0.8f, 6f, 1f, 0f), onError = it) }
            expectLockedReject { backend.updateObjectLightImage(targetId, LightImageParams(UUID.randomUUID(), 1.2f, 0.4f, 0.1f), onError = it) }
            expectLockedReject { backend.updateObjectFlexible(targetId, FlexibleParams(softness = 2), onError = it) }
            expectLockedReject { backend.updateObjectPhysics(targetId, ObjectPhysicsData(density = 500f), onError = it) }
            expectLockedReject { backend.updateObjectReflectionProbe(targetId, ReflectionProbeParams(ambiance = 0.5f), onError = it) }
            expectLockedReject { backend.updateObjectAnimesh(targetId, enabled = true, onError = it) }
            expectLockedReject {
                backend.updateObjectFlags(
                    localId = targetId,
                    usePhysics = true,
                    isTemporary = false,
                    isPhantom = true,
                    castShadows = true,
                    onError = it,
                )
            }
            expectLockedReject { backend.updateObjectClickAction(targetId, 1, onError = it) }
            expectLockedReject { backend.updateObjectMaterial(targetId, PhysicalMaterial.METAL, onError = it) }
            expectLockedReject { backend.updateObjectSale(targetId, saleType = 1, salePrice = 10, onError = it) }
            expectLockedReject { backend.renameObject(targetId, name = "Renamed", description = "Desc", onError = it) }
            expectLockedReject { backend.createTaskScript(targetId, "BlockedScript", onError = it) }
            expectLockedReject { backend.createTaskNotecard(targetId, "BlockedNote", onError = it) }
        }
        expectLockedReject {
            backend.removeTaskInventoryItem(
                localId = child.localId,
                objectId = child.fullId!!,
                itemId = seededItem.itemId,
                onError = it,
            )
        }

        // Planar texture align against a locked target produces zero updates and reports locked error.
        var planarError: String? = null
        val planarResult = backend.applyPlanarTextureAlign(
            selectedLocalIds = listOf(root.localId, unlockedPeer.localId),
            faceIndex = 0,
            forcePlanarOnTargets = true,
            onError = { planarError = it },
        )
        assertTrue(planarResult.updates.isEmpty())
        assertEquals(OfflineSceneBuildBackend.OFFLINE_LOCKED_OBJECT_MESSAGE, planarError)

        // Geometry snap align on a locked root returns null and reports locked error.
        var snapError: String? = null
        val snapResult = backend.applyGeometrySnapAlign(
            root = state.scene.get(root.localId)!!,
            sourceTarget = GeometrySnapTarget(
                kind = GeometrySnapKind.FACE_CENTER,
                position = rootBefore.position,
                normal = Vec3(1f, 0f, 0f),
            ),
            destinationTarget = GeometrySnapTarget(
                kind = GeometrySnapKind.FACE_CENTER,
                position = unlockedPeer.position,
                normal = Vec3(-1f, 0f, 0f),
            ),
            onError = { snapError = it },
        )
        assertNull(snapResult)
        assertEquals(OfflineSceneBuildBackend.OFFLINE_LOCKED_OBJECT_MESSAGE, snapError)

        // Scene and undo history remain completely unchanged after all rejected mutations.
        assertEquals(rootBefore, state.scene.get(root.localId))
        assertEquals(childBefore, state.scene.get(child.localId))
        assertEquals(listOf(seededItem), state.taskInventoryFor(child.localId))
        assertEquals(historyBefore, state.nextUndoEntry?.id)

        // Duplicating a locked linkset root still succeeds and clones both root and child.
        assertTrue(backend.duplicateObject(root.localId))
        assertEquals(5, state.primsSnapshot().size)

        // Unlocking the root succeeds and restores subsequent edits on both root and child.
        assertTrue(
            backend.setObjectPermissionMask(
                localId = root.localId,
                field = ObjectPermissionsLogic.FIELD_OWNER,
                newMask = app.linkpoint.core.model.InventoryPermissions.PERM_ALL,
                previousMask = lockedOwnerMask,
            ),
        )
        assertFalse(backend.isObjectLocked(root.localId))
        assertFalse(backend.isObjectLocked(child.localId))
        assertTrue(backend.renameObject(child.localId, name = "Unlocked Child", description = "OK"))
        assertEquals("Unlocked Child", state.inspectInfoFor(child.localId)?.name)
    }

    @Test
    fun duplicateLinksetRootClonesSubtreeMetadataMaterialsInventoryAndSupportsAtomicUndoRedo() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val childA = state.createPrim(OfflinePrimShapePreset.SPHERE, position = Vec3(122f, 128f, 26f))
        val childB = state.createPrim(OfflinePrimShapePreset.CYLINDER, position = Vec3(120f, 131f, 27f))
        val root = state.createPrim(OfflinePrimShapePreset.BOX, position = Vec3(120f, 128f, 25f))
        assertTrue(backend.linkObjects(listOf(childA.localId, childB.localId, root.localId)))

        val linkedRoot = state.scene.get(root.localId)!!
        val linkedChildA = state.scene.get(childA.localId)!!
        val linkedChildB = state.scene.get(childB.localId)!!

        val rootOverride = MaterialOverride(metallicFactor = 0.75f, roughnessFactor = 0.25f)
        val childOverride = MaterialOverride(metallicFactor = 0.15f, roughnessFactor = 0.85f)
        val rootLegacy = LegacyMaterial(
            normMap = UUID.randomUUID(),
            specMap = UUID.randomUUID(),
            specExp = 90,
            envIntensity = 30,
        )
        val childLegacy = LegacyMaterial(
            normMap = UUID.randomUUID(),
            specMap = UUID.randomUUID(),
            specExp = 180,
            envIntensity = 60,
        )
        state.scene.setLocalFaceOverride(root.localId, 0, rootOverride)
        state.scene.setLocalFaceOverride(childA.localId, 1, childOverride)
        state.scene.setLocalLegacyMaterial(root.localId, 0, rootLegacy)
        state.scene.setLocalLegacyMaterial(childB.localId, 2, childLegacy)

        assertTrue(backend.renameObject(root.localId, name = "Chair Root", description = "Main frame"))
        assertTrue(backend.renameObject(childA.localId, name = "Chair Seat", description = "Cushion"))
        val rootItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = linkedRoot.fullId ?: UUID(0L, root.localId),
            assetId = UUID.randomUUID(),
            name = "Sit Script",
            description = "Seat pose",
            assetType = 10,
            invType = 10,
        )
        val childItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = linkedChildB.fullId ?: UUID(0L, childB.localId),
            assetId = UUID.randomUUID(),
            name = "Readme",
            description = "Notes",
            assetType = 7,
            invType = 7,
        )
        state.setTaskInventoryInternal(root.localId, listOf(rootItem))
        state.setTaskInventoryInternal(childB.localId, listOf(childItem))
        state.selectPrim(root.localId)
        val beforeSelected = state.selectedLocalIds

        assertTrue(backend.duplicateObject(root.localId))
        assertEquals(6, state.primsSnapshot().size)
        assertEquals(OfflineSceneEditKind.CREATE, state.nextUndoEntry?.kind)

        val dupRootId = state.selectedLocalIds.single()
        assertTrue(dupRootId != root.localId)
        val dupRoot = state.scene.get(dupRootId)!!
        assertEquals(0L, dupRoot.parentId)
        assertEquals(linkedRoot.position.x + 0.5f, dupRoot.position.x, 1e-4f)
        assertEquals(linkedRoot.position.y, dupRoot.position.y, 1e-4f)
        assertEquals(linkedRoot.position.z, dupRoot.position.z, 1e-4f)

        val dupChildren = state.primsSnapshot().filter { it.parentId == dupRootId }.sortedBy { it.localId }
        assertEquals(2, dupChildren.size)
        val dupChildA = dupChildren.single { it.params == linkedChildA.params }
        val dupChildB = dupChildren.single { it.params == linkedChildB.params }

        assertEquals(linkedChildA.position, dupChildA.position)
        assertEquals(linkedChildA.rotation, dupChildA.rotation)
        assertEquals(linkedChildB.position, dupChildB.position)
        assertEquals(linkedChildB.rotation, dupChildB.rotation)

        // Face overrides and local legacy materials copied for root and children.
        assertEquals(rootOverride, state.scene.overridesFor(dupRootId)?.get(0))
        assertEquals(childOverride, state.scene.overridesFor(dupChildA.localId)?.get(1))
        assertEquals(rootLegacy, state.scene.localLegacyMaterialsFor(dupRootId)?.get(0))
        assertEquals(childLegacy, state.scene.localLegacyMaterialsFor(dupChildB.localId)?.get(2))

        // Inspect info copied with updated objectId.
        val dupRootInfo = state.inspectInfoFor(dupRootId)
        assertNotNull(dupRootInfo)
        assertEquals("Chair Root", dupRootInfo?.name)
        assertEquals("Main frame", dupRootInfo?.description)
        assertEquals(dupRoot.fullId, dupRootInfo?.objectId)
        val dupChildAInfo = state.inspectInfoFor(dupChildA.localId)
        assertEquals("Chair Seat", dupChildAInfo?.name)
        assertEquals(dupChildA.fullId, dupChildAInfo?.objectId)

        // Task inventory copied with fresh itemId and updated parentId.
        val dupRootInv = state.taskInventoryFor(dupRootId)
        assertEquals(1, dupRootInv.size)
        assertEquals("Sit Script", dupRootInv[0].name)
        assertTrue(dupRootInv[0].itemId != rootItem.itemId)
        assertEquals(dupRoot.fullId, dupRootInv[0].parentId)

        val dupChildBInv = state.taskInventoryFor(dupChildB.localId)
        assertEquals(1, dupChildBInv.size)
        assertEquals("Readme", dupChildBInv[0].name)
        assertTrue(dupChildBInv[0].itemId != childItem.itemId)
        assertEquals(dupChildB.fullId, dupChildBInv[0].parentId)

        // Single undo removes all 3 cloned prims and restores selection & metadata atomically.
        assertNotNull(state.undo())
        assertEquals(3, state.primsSnapshot().size)
        assertEquals(beforeSelected, state.selectedLocalIds)
        assertNull(state.scene.get(dupRootId))
        assertNull(state.scene.get(dupChildA.localId))
        assertNull(state.scene.get(dupChildB.localId))
        assertTrue(state.scene.overridesFor(dupRootId).isNullOrEmpty())
        assertTrue(state.scene.localLegacyMaterialsFor(dupChildB.localId).isNullOrEmpty())
        assertNull(state.inspectInfoFor(dupRootId))
        assertTrue(state.taskInventoryFor(dupRootId).isEmpty())

        // Single redo restores all 3 cloned prims, overrides, legacy materials, inspect info, and inventory.
        assertNotNull(state.redo())
        assertEquals(6, state.primsSnapshot().size)
        assertEquals(listOf(dupRootId), state.selectedLocalIds)
        assertEquals(rootOverride, state.scene.overridesFor(dupRootId)?.get(0))
        assertEquals(childLegacy, state.scene.localLegacyMaterialsFor(dupChildB.localId)?.get(2))
        assertEquals("Chair Root", state.inspectInfoFor(dupRootId)?.name)
        assertEquals(1, state.taskInventoryFor(dupRootId).size)
        assertEquals(1, state.taskInventoryFor(dupChildB.localId).size)
    }

    @Test
    fun duplicateLinksetEnforcesMaxPrimsCapBeforeAllocatingIds() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val child = state.createPrim(OfflinePrimShapePreset.SPHERE, position = Vec3(122f, 128f, 25f))
        val root = state.createPrim(OfflinePrimShapePreset.BOX, position = Vec3(120f, 128f, 25f))
        assertTrue(backend.linkObjects(listOf(child.localId, root.localId)))

        // Fill scene to MAX_PRIMS - 1 so duplicating the 2-prim linkset exceeds MAX_PRIMS.
        while (state.scene.size < PrimforgeProjectCodec.MAX_PRIMS - 1) {
            val id = state.allocateLocalId()
            state.scene.putObject(
                SimObject(
                    localId = id,
                    fullId = UUID(0L, id),
                    position = Vec3(100f, 100f, 25f),
                ),
            )
        }
        assertEquals(PrimforgeProjectCodec.MAX_PRIMS - 1, state.scene.size)

        val expectedNextId = state.allocateLocalId()
        val sizeBefore = state.scene.size
        var errorMessage: String? = null
        assertFalse(backend.duplicateObject(root.localId, onError = { errorMessage = it }))
        assertNotNull(errorMessage)
        assertTrue(errorMessage!!.contains(PrimforgeProjectCodec.MAX_PRIMS.toString()))
        assertEquals(sizeBefore, state.scene.size)
        // Verify no local IDs were burned by the rejected duplicateObject call.
        assertEquals(expectedNextId + 1L, state.allocateLocalId())
    }

    @Test
    fun applyBaseMaterialRejectsSyntheticLocalTextureUuidWithoutMutatingSceneOrUndoHistory() = runBlocking {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prim = state.primarySelectedPrim()!!
        val objId = prim.fullId!!

        // Seed a valid base material first so we verify existing materialIds stay intact on rejection.
        assertTrue(backend.applyBaseMaterial(prim.localId, objId, listOf(0), BLANK_MATERIAL_ASSET_ID))
        assertEquals(BLANK_MATERIAL_ASSET_ID, state.scene.get(prim.localId)!!.materialIds[0])
        val revisionBefore = state.revision
        val historyRevisionBefore = state.historyRevision
        val nextUndoBefore = state.nextUndoEntry

        val syntheticLocalTextureUuid = UUID.fromString("4c504c54-4c54-4123-8123-000000000001")
        assertTrue(LocalTextureRegistry.isLocalTextureId(syntheticLocalTextureUuid))

        var reportedError: String? = null
        val applied = backend.applyBaseMaterial(
            localId = prim.localId,
            objectId = objId,
            faceIndices = listOf(0),
            materialId = syntheticLocalTextureUuid,
            onError = { reportedError = it },
        )

        assertFalse(applied)
        assertEquals(OfflineSceneBuildBackend.OFFLINE_LOCAL_TEXTURE_BASE_MATERIAL_MESSAGE, reportedError)
        assertEquals(BLANK_MATERIAL_ASSET_ID, state.scene.get(prim.localId)!!.materialIds[0])
        assertEquals(revisionBefore, state.revision)
        assertEquals(historyRevisionBefore, state.historyRevision)
        assertEquals(nextUndoBefore, state.nextUndoEntry)

        // NIL_UUID continues to clear the base material and overrides cleanly.
        var clearError: String? = null
        assertTrue(
            backend.applyBaseMaterial(
                localId = prim.localId,
                objectId = objId,
                faceIndices = listOf(0),
                materialId = Llsd.NIL_UUID,
                onError = { clearError = it },
            ),
        )
        assertNull(clearError)
        assertEquals(Llsd.NIL_UUID, state.scene.get(prim.localId)!!.materialIds[0])
    }

    @Test
    fun customFormatErrorReceivesAllTypedOfflineBuildErrors() = runBlocking {
        val state = OfflineBuildStudioState()
        val capturedErrors = mutableListOf<OfflineBuildError>()
        var localeTag = "en"
        val backend = OfflineSceneBuildBackend(
            state = state,
            formatError = { error ->
                capturedErrors += error
                "[$localeTag]$error"
            },
        )

        // Dynamic disconnectedMessage updates immediately when localeTag changes.
        assertEquals("[en]SimulatorOnly", backend.disconnectedMessage)
        localeTag = "es"
        assertEquals("[es]SimulatorOnly", backend.disconnectedMessage)

        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val primA = state.primarySelectedPrim()!!
        val objId = primA.fullId!!

        // SimulatorOnly callbacks
        var err: String? = null
        assertFalse(backend.requestTaskInventory(primA.localId) { err = it })
        assertEquals("[es]SimulatorOnly", err)

        // GroupDeedUnsupported callbacks
        assertFalse(backend.setObjectGroup(primA.localId, UUID.randomUUID()) { err = it })
        assertEquals("[es]GroupDeedUnsupported", err)
        assertFalse(backend.deedObjectToGroup(primA.localId, UUID.randomUUID()) { err = it })
        assertEquals("[es]GroupDeedUnsupported", err)

        // ScriptExecutionUnsupported callbacks
        assertFalse(backend.setScriptRunning(objId, UUID.randomUUID(), running = true) { err = it })
        assertEquals("[es]ScriptExecutionUnsupported", err)
        assertFalse(backend.resetScript(objId, UUID.randomUUID()) { err = it })
        assertEquals("[es]ScriptExecutionUnsupported", err)

        // LocalTextureBaseMaterial callback
        val syntheticLocalUuid = UUID.fromString("4c504c54-4c54-4123-8123-000000000001")
        assertFalse(backend.applyBaseMaterial(primA.localId, objId, listOf(0), syntheticLocalUuid) { err = it })
        assertEquals("[es]LocalTextureBaseMaterial", err)

        // NotecardBodyTooLarge callback
        assertTrue(backend.createTaskNotecard(primA.localId, "BigNote"))
        val note = state.taskInventoryFor(primA.localId).single { it.isNotecard }
        val oversized = "x".repeat(NotecardParser.MAX_NOTECARD_BODY_BYTES + 5)
        assertFalse(backend.updateTaskNotecardBody(primA.localId, note.itemId, oversized) { err = it })
        assertEquals(
            "[es]${OfflineBuildError.NotecardBodyTooLarge(byteCount = NotecardParser.MAX_NOTECARD_BODY_BYTES + 5)}",
            err,
        )

        // LinksetSpanExceeded (finite distance)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val primB = state.primarySelectedPrim()!!
        assertTrue(backend.editObjectTransform(primB.localId, position = Vec3(primA.position.x + 80f, primA.position.y, primA.position.z)))
        assertFalse(backend.linkObjects(listOf(primA.localId, primB.localId)) { err = it })
        val finiteSpanError = capturedErrors.last() as OfflineBuildError.LinksetSpanExceeded
        assertNotNull(finiteSpanError.spanMeters)
        assertTrue(finiteSpanError.spanMeters!! > LinksetRules.MAX_LINK_DISTANCE_METERS)

        // LinksetSpanExceeded (non-finite distance)
        state.scene.updateObjectLocal(primB.localId) { it.copy(position = Vec3(Float.NaN, primA.position.y, primA.position.z)) }
        assertFalse(backend.linkObjects(listOf(primA.localId, primB.localId)) { err = it })
        val nonFiniteSpanError = capturedErrors.last() as OfflineBuildError.LinksetSpanExceeded
        assertNull(nonFiniteSpanError.spanMeters)
        assertTrue(
            OfflineSceneBuildBackend.formatDefaultError(nonFiniteSpanError).contains("non-finite distance"),
        )

        // Restore finite position, then test LockedObject (including updateObjectMedia failure message)
        state.scene.updateObjectLocal(primB.localId) { it.copy(position = primA.position) }
        val infoA = state.inspectInfoFor(primA.localId)!!
        assertTrue(
            backend.setObjectPermissionMask(
                localId = primA.localId,
                field = ObjectPermissionsLogic.FIELD_OWNER,
                newMask = infoA.ownerMask and InventoryPermissions.PERM_MOVE.inv(),
                previousMask = infoA.ownerMask,
            ),
        )
        val mediaResult = backend.updateObjectMedia(
            localId = primA.localId,
            faceIndices = listOf(0),
            entry = MediaEntry(homeUrl = "https://example.org", currentUrl = "https://example.org"),
            onError = { err = it },
        )
        assertTrue(mediaResult.isFailure)
        assertEquals("[es]LockedObject", err)
        assertEquals("[es]LockedObject", mediaResult.exceptionOrNull()?.message)

        // LinksetTooManyPrims callback
        val linkState = OfflineBuildStudioState()
        val linkBackend = OfflineSceneBuildBackend(
            state = linkState,
            formatError = { error -> "[$localeTag]$error" },
        )
        val linkIds = buildList {
            repeat(LinksetRules.MAX_LINKSET_PRIMS + 1) {
                val id = linkState.allocateLocalId()
                linkState.scene.putObject(
                    SimObject(
                        localId = id,
                        fullId = UUID(0L, id),
                        position = Vec3(128f, 128f, 25f),
                    ),
                )
                add(id)
            }
        }
        assertFalse(linkBackend.linkObjects(linkIds) { err = it })
        assertEquals(
            "[es]${OfflineBuildError.LinksetTooManyPrims(primCount = LinksetRules.MAX_LINKSET_PRIMS + 1)}",
            err,
        )

        // MaxPrimsExceeded callback
        val capState = OfflineBuildStudioState()
        val capBackend = OfflineSceneBuildBackend(
            state = capState,
            formatError = { error -> "[$localeTag]$error" },
        )
        assertTrue(capBackend.rezPrim(PrimPreset.BOX))
        val targetPrim = capState.primarySelectedPrim()!!
        while (capState.scene.size < PrimforgeProjectCodec.MAX_PRIMS) {
            val fillerId = capState.allocateLocalId()
            capState.scene.putObject(
                SimObject(
                    localId = fillerId,
                    fullId = UUID(0L, fillerId),
                    position = Vec3(128f, 128f, 25f),
                ),
            )
        }
        assertFalse(capBackend.duplicateObject(targetPrim.localId) { err = it })
        assertEquals(
            "[es]${OfflineBuildError.MaxPrimsExceeded(primCount = 1)}",
            err,
        )
    }
}
