package app.linkpoint.core.scene

import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PrimforgeProject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.util.UUID

class StudioPlanFoliageRezTest {
    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(30)

    private class FakeFoliageRezSession : StudioPlanRezSession {
        override val state = MutableStateFlow(ConnectionState.CONNECTED)
        override val parcel = MutableStateFlow<ParcelInfo?>(
            ParcelInfo(
                localId = 1,
                name = "Sandbox",
                description = "",
                areaSqm = 1024,
                ownerId = SELF_ID,
                maxPrims = 100,
                totalPrims = 0,
                musicUrl = "",
                mediaUrl = "",
                parcelFlags = ParcelFlags.CREATE_OBJECTS,
            ),
        )
        override val region = MutableStateFlow<RegionInfo?>(
            RegionInfo(name = "Sandbox Region", access = 21, handle = 0x10002000L),
        )
        override val agentPosition = MutableStateFlow<Vec3?>(Vec3(128f, 128f, 25f))
        override val selfId: UUID = SELF_ID
        override val activeGroupId = MutableStateFlow<UUID?>(null)
        override val groups = MutableStateFlow<List<GroupInfo>>(emptyList())
        override val rlvaAllowsRez: Boolean = true
        override val localTextures = LocalTextureRegistry()
        override val scene = SceneStore()
        override val objectProperties = MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>(emptyMap())

        val rezzedPrims = ArrayList<PrimPreset>()
        val rezzedFoliage = ArrayList<Triple<Int, Int?, Long>>()
        val shapeUpdates = ArrayList<Long>()
        val transformUpdates = ArrayList<Triple<Long, Vec3?, Vec3?>>()
        val renameUpdates = ArrayList<Triple<Long, String, String>>()
        val flagUpdates = ArrayList<Long>()
        val textureUpdates = ArrayList<Long>()
        val lightUpdates = ArrayList<Long>()
        val linkCalls = ArrayList<List<Long>>()
        private var nextLocalId = 7001L

        override suspend fun requestTextureUploadQuote(name: String, description: String): AssetUploadQuote = throw UnsupportedOperationException()

        override suspend fun uploadTexture(
            name: String,
            imageBytes: ByteArray,
            description: String,
            quote: AssetUploadQuote?,
        ): UploadedAssetResult = throw UnsupportedOperationException()

        override suspend fun requestMaterialUploadQuote(name: String, description: String): AssetUploadQuote = throw UnsupportedOperationException()

        override suspend fun uploadMaterialAsset(
            name: String,
            gltfMaterialBytes: ByteArray,
            description: String,
            quote: AssetUploadQuote?,
        ): UploadedAssetResult = throw UnsupportedOperationException()

        override fun queueFaceMaterialApply(objectId: UUID, side: Int, assetId: UUID): Boolean = true
        override suspend fun flushMaterialUpdates(): Boolean = true

        override fun rezPrim(preset: PrimPreset, addFlags: Long): Vec3 {
            rezzedPrims += preset
            val target = Vec3(130f, 128f, 25f)
            val id = nextLocalId++
            scene.process(
                Received(
                    Msg.ObjectUpdate,
                    ObjectPackets.full(
                        ObjectSpec(
                            localId = id,
                            fullId = UUID(0x2000, id),
                            pcode = PCode.PRIM,
                            updateFlags = addFlags,
                            position = target,
                            params = PrimParams(pathCurve = preset.pathCurve, profileCurve = preset.profileCurve),
                        ),
                    ),
                ),
            )
            return target
        }

        override fun rezFoliage(pcode: Int, speciesId: Int?, addFlags: Long): Vec3 {
            rezzedFoliage += Triple(pcode, speciesId, addFlags)
            val target = Vec3(130f, 128f, 25f)
            val id = nextLocalId++
            val wirePcode = if (PCode.isGrass(pcode)) PCode.GRASS else PCode.TREE
            val resolvedSpecies = FoliageMeshGenerator.normalizedSpeciesId(wirePcode, speciesId)
            scene.process(
                Received(
                    Msg.ObjectUpdate,
                    ObjectPackets.full(
                        ObjectSpec(
                            localId = id,
                            fullId = UUID(0x3000, id),
                            pcode = wirePcode,
                            treeSpecies = resolvedSpecies,
                            updateFlags = addFlags,
                            position = target,
                        ),
                    ),
                ),
            )
            return target
        }

        override fun inspectObject(localId: Long) = Unit
        override fun deselectObject(localId: Long) = Unit

        override fun updateObjectShape(localId: Long, params: PrimParams) {
            shapeUpdates += localId
        }

        override fun editObjectTransform(localId: Long, position: Vec3?, rotationXyz: Vec3?, scale: Vec3?) {
            transformUpdates += Triple(localId, position, scale)
        }

        override fun renameObject(localId: Long, name: String, description: String) {
            renameUpdates += Triple(localId, name, description)
        }

        override fun updateObjectFlags(
            localId: Long,
            usePhysics: Boolean,
            isTemporary: Boolean,
            isPhantom: Boolean,
            castShadows: Boolean,
        ) {
            flagUpdates += localId
        }

        override fun updateObjectLight(localId: Long, params: LightParams?) {
            lightUpdates += localId
        }

        override fun updateObjectLightImage(localId: Long, params: LightImageParams?) = Unit
        override fun updateObjectFlexible(localId: Long, params: FlexibleParams?) = Unit

        override fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry) {
            textureUpdates += localId
        }

        override fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData) = Unit
        override fun updateObjectReflectionProbe(localId: Long, params: ReflectionProbeParams?) = Unit
        override fun updateObjectAnimesh(localId: Long, enabled: Boolean) = Unit
        override fun updateObjectClickAction(localId: Long, clickAction: Int) = Unit

        override fun linkObjects(localIds: List<Long>) {
            linkCalls += localIds
        }

        override fun delinkObjects(localIds: List<Long>) = Unit
        override fun deleteObject(localId: Long) = Unit
    }

    @Test
    fun `StudioPlanRezCoordinator rezzes foliage via rezFoliage and skips unsupported prim and linkset mutations`() = runTest {
        val session = FakeFoliageRezSession()
        val coordinator = StudioPlanRezCoordinator(session = session, rezObjectTimeoutMs = 2_000L)

        val rootPrim = LocalScenePrim(
            localId = 1L,
            name = "Planter Box",
            x = 0f,
            y = 0f,
            z = 0f,
            sx = 2f,
            sy = 2f,
            sz = 0.5f,
        )
        val oakTree = LocalScenePrim(
            localId = 2L,
            parentId = 1L, // Unsupported linkset parenting on foliage — must not be passed to linkObjects
            name = "Oak Tree",
            x = 0f,
            y = 0f,
            z = 2f,
            sx = 4f,
            sy = 4f,
            sz = 8f,
            pcode = PCode.TREE,
            treeSpecies = 1,
            updateFlags = StudioPlanFlags(usePhysics = true).toUpdateFlags(),
            light = LightParams(colorR = 1f, colorG = 1f, colorB = 1f, intensity = 1f, radius = 5f, falloff = 0.5f, cutoff = 0f),
            inspectInfo = ObjectInspectInfo(
                objectId = UUID(0x1234, 2L),
                name = "Oak Tree",
                description = "Park Oak",
            ),
        )
        val grassPatch = LocalScenePrim(
            localId = 3L,
            name = "Meadow Grass",
            x = 3f,
            y = 0f,
            z = 0.75f,
            sx = 10f,
            sy = 10f,
            sz = 1.5f,
            pcode = PCode.GRASS,
            treeSpecies = 4,
            inspectInfo = ObjectInspectInfo(
                objectId = UUID(0x1234, 3L),
                name = "Meadow Grass",
                description = "Wild grass",
            ),
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectName = "Foliage Park"),
            prims = listOf(rootPrim, oakTree, grassPatch),
        )

        val outcome = coordinator.rezOrReconcileProject(project = project)
        assertTrue("Expected Completed outcome, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(3, completed.rezzedCount)

        // Standard prim used rezPrim; tree & grass used rezFoliage with original pcode and species.
        assertEquals(listOf(PrimPreset.BOX), session.rezzedPrims)
        assertEquals(
            listOf(
                Triple(PCode.TREE, 1, SimObject.FLAGS_CREATE_SELECTED),
                Triple(PCode.GRASS, 4, SimObject.FLAGS_CREATE_SELECTED),
            ),
            session.rezzedFoliage,
        )

        // Only the standard prim (localId 7001) should receive shape/flag/light updates; foliage (7002, 7003) skipped.
        assertEquals(listOf(7001L), session.shapeUpdates)
        assertEquals(listOf(7001L), session.flagUpdates)
        assertTrue(session.lightUpdates.isEmpty())
        assertTrue(session.textureUpdates.isEmpty())
        // Linkset wire mutation skipped because only foliage was parented to rootPrim.
        assertTrue(session.linkCalls.isEmpty())

        // Foliage still received supported transform, name, and description updates.
        assertEquals(
            listOf(
                Triple(7001L, "Planter Box", ""),
                Triple(7002L, "Oak Tree", "Park Oak"),
                Triple(7003L, "Meadow Grass", "Wild grass"),
            ),
            session.renameUpdates,
        )
        assertEquals(3, session.transformUpdates.size)
        assertEquals(Vec3(4f, 4f, 8f), session.transformUpdates[1].third)
        assertEquals(Vec3(10f, 10f, 1.5f), session.transformUpdates[2].third)
    }

    @Test
    fun `evaluateProjectCompatibility warns on foliage with unsupported prim-only properties or linkset parenting`() {
        val cleanTree = LocalScenePrim(
            localId = 1L,
            name = "Clean Pine",
            x = 0f,
            y = 0f,
            z = 2f,
            sx = 4f,
            sy = 4f,
            sz = 8f,
            pcode = PCode.TREE,
            treeSpecies = 0,
            inspectInfo = ObjectInspectInfo(
                objectId = UUID(0x1234, 1L),
                name = "Clean Pine",
                description = "A pine tree",
            ),
        )
        val cleanProject = PrimforgeProject(
            manifest = PfsManifest(projectName = "Clean Foliage"),
            prims = listOf(cleanTree),
        )
        val cleanCompat = evaluateProjectCompatibility(cleanProject)
        assertFalse(cleanCompat.hasWarnings)

        val linkedTree = cleanTree.copy(localId = 2L, parentId = 10L, name = "Linked Oak")
        val lightGrass = LocalScenePrim(
            localId = 3L,
            name = "Glowing Grass",
            x = 2f,
            y = 0f,
            z = 0.75f,
            sx = 10f,
            sy = 10f,
            sz = 1.5f,
            pcode = PCode.GRASS,
            treeSpecies = 2,
            light = LightParams(colorR = 1f, colorG = 1f, colorB = 1f, intensity = 1f, radius = 4f, falloff = 0.5f, cutoff = 0f),
        )
        val parentBox = LocalScenePrim(
            localId = 10L,
            name = "Box",
            x = 0f,
            y = 0f,
            z = 0f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
        )
        val dirtyProject = PrimforgeProject(
            manifest = PfsManifest(projectName = "Mixed Foliage"),
            prims = listOf(parentBox, linkedTree, lightGrass),
        )
        val dirtyCompat = evaluateProjectCompatibility(dirtyProject)
        assertEquals(
            listOf(StudioPlanCompatibilityWarningKind.FOLIAGE_UNSUPPORTED_PROPERTIES),
            dirtyCompat.warnings.map { it.kind },
        )
        assertEquals(2, dirtyCompat.warnings.single().affectedPrimCount)
        assertEquals(listOf("Linked Oak", "Glowing Grass"), dirtyCompat.warnings.single().affectedPrimNames)
    }

    companion object {
        private val SELF_ID = UUID.fromString("11111111-1111-1111-1111-111111111111")
    }
}
