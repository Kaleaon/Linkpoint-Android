package app.linkpoint.core.scene

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.createTestViewerSession
import app.linkpoint.core.image.DecodedLocalTextureRgba
import app.linkpoint.core.image.LocalTexturePngCodec
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.MinimalRgbaPngCodec
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PrimforgeProject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.util.Collections
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class StudioPlanCollaboratorsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class MinimalSession(
        override val scene: SceneStore = SceneStore(),
        initialCapabilities: Map<String, String> = emptyMap(),
        private val gridPbrMaterials: Map<UUID, GltfMaterial> = emptyMap(),
        val fetchedMaterialIds: MutableList<UUID> = ArrayList(),
        var onFetchBasePbrMaterial: (suspend (UUID) -> GltfMaterial?)? = null,
    ) : StudioPlanRezSession {
        override val state = MutableStateFlow(ConnectionState.CONNECTED)
        override val parcel = MutableStateFlow<ParcelInfo?>(null)
        override val region = MutableStateFlow<RegionInfo?>(null)
        override val agentPosition = MutableStateFlow<Vec3?>(Vec3(128f, 128f, 25f))
        override val activeGroupId = MutableStateFlow<UUID?>(null)
        override val groups = MutableStateFlow<List<GroupInfo>>(emptyList())
        override val localTextures = LocalTextureRegistry()
        override val capabilities = MutableStateFlow(initialCapabilities)
        override val selfId: UUID = UUID.fromString("11111111-1111-1111-1111-111111111111")
        override val rlvaAllowsRez: Boolean = true
        override val rlvaAllowsEdit: Boolean = true
        override val objectProperties = MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>(emptyMap())

        override suspend fun fetchBasePbrMaterial(assetId: UUID): GltfMaterial? {
            fetchedMaterialIds += assetId
            onFetchBasePbrMaterial?.let { return it(assetId) }
            return gridPbrMaterials[assetId]
        }

        override fun rezPrim(preset: PrimPreset, addFlags: Long): Vec3? = Vec3(128f, 128f, 25f)
        override fun updateObjectShape(localId: Long, params: PrimParams) = Unit
        override fun editObjectTransform(localId: Long, position: Vec3?, rotationXyz: Vec3?, scale: Vec3?) = Unit
        override fun renameObject(localId: Long, name: String, description: String) = Unit
        override fun updateObjectFlags(
            localId: Long,
            usePhysics: Boolean,
            isTemporary: Boolean,
            isPhantom: Boolean,
            castShadows: Boolean,
        ) = Unit
        override fun updateObjectLight(localId: Long, params: LightParams?) = Unit
        override fun updateObjectLightImage(localId: Long, params: LightImageParams?) = Unit
        override fun updateObjectFlexible(localId: Long, params: FlexibleParams?) = Unit
        override fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry) = Unit
        override fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData) = Unit
        override fun updateObjectReflectionProbe(localId: Long, params: ReflectionProbeParams?) = Unit
        override fun updateObjectAnimesh(localId: Long, enabled: Boolean) = Unit
        override fun updateObjectClickAction(localId: Long, clickAction: Int) = Unit
        override fun linkObjects(localIds: List<Long>) = Unit
        override fun delinkObjects(localIds: List<Long>) = Unit
        override fun deleteObject(localId: Long) = Unit
        override fun inspectObject(localId: Long) = Unit
        override fun deselectObject(localId: Long) = Unit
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

        fun emitObject(
            localId: Long,
            parent: Long = 0L,
            position: Vec3 = Vec3.ZERO,
            rotation: Quat = Quat.IDENTITY,
        ) {
            scene.process(
                Received(
                    Msg.ObjectUpdate,
                    ObjectPackets.full(
                        ObjectSpec(
                            localId = localId,
                            fullId = UUID(0x1234L, localId),
                            parent = parent,
                            position = position,
                            rotation = rotation,
                        ),
                    ),
                ),
            )
        }
    }

    @Test
    fun resolveStudioTextureUuidForWireSanitizesSyntheticAndBundledUuids() {
        val gridUuid = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
        val bundledUuid = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb")
        val promotedTarget = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc")
        val localSynthetic = LocalTextureRegistry()
            .register("local.png", 1, 1, byteArrayOf(1, 2, 3, 4), hasAlpha = false)
            .first.id

        assertEquals(
            gridUuid,
            resolveStudioTextureUuidForWire(gridUuid, emptyMap(), setOf(bundledUuid)),
        )
        assertEquals(
            Llsd.NIL_UUID,
            resolveStudioTextureUuidForWire(bundledUuid, emptyMap(), setOf(bundledUuid)),
        )
        assertEquals(
            promotedTarget,
            resolveStudioTextureUuidForWire(bundledUuid, mapOf(bundledUuid to promotedTarget), setOf(bundledUuid)),
        )
        assertEquals(
            Llsd.NIL_UUID,
            resolveStudioTextureUuidForWire(localSynthetic, emptyMap(), emptySet()),
        )
        assertEquals(
            Llsd.NIL_UUID,
            resolveStudioTextureUuidForWire(bundledUuid, mapOf(bundledUuid to localSynthetic), setOf(bundledUuid)),
        )
    }

    @Test
    fun primPropertyApplierResolvesParentLocalWireTransformForLinkedChild() {
        val session = MinimalSession()
        val parentRot = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2.0).toFloat())
        val parentPos = Vec3(100f, 100f, 25f)
        val childWorldPos = Vec3(100f, 102f, 26f)
        val childWorldRot = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), Math.PI.toFloat())
        session.emitObject(localId = 10L, position = parentPos, rotation = parentRot)
        session.emitObject(localId = 11L, parent = 10L, position = Vec3.ZERO, rotation = Quat.IDENTITY)

        val applier = StudioPlanPrimPropertyApplier(session)
        val (rootWirePos, rootWireRot) = applier.resolveWireTransform(10L, parentPos, parentRot)
        assertEquals(parentPos.x, rootWirePos.x, 1e-4f)
        assertEquals(parentPos.y, rootWirePos.y, 1e-4f)
        assertEquals(parentPos.z, rootWirePos.z, 1e-4f)
        assertEquals(parentRot.w, rootWireRot.w, 1e-4f)

        val (childWirePos, childWireRot) = applier.resolveWireTransform(11L, childWorldPos, childWorldRot)
        val reconstructedWorldPos = parentPos + parentRot.rotate(childWirePos)
        assertEquals(childWorldPos.x, reconstructedWorldPos.x, 1e-3f)
        assertEquals(childWorldPos.y, reconstructedWorldPos.y, 1e-3f)
        assertEquals(childWorldPos.z, reconstructedWorldPos.z, 1e-3f)
        val reconstructedWorldRot = (parentRot * childWireRot).normalized()
        val dot = reconstructedWorldRot.x * childWorldRot.x +
            reconstructedWorldRot.y * childWorldRot.y +
            reconstructedWorldRot.z * childWorldRot.z +
            reconstructedWorldRot.w * childWorldRot.w
        assertTrue("Expected reconstructed rotation to match target", kotlin.math.abs(dot) > 0.999f)
    }

    @Test
    fun linksetReconcilerOrdersRootsBeforeChildrenAndSortsLinkGroupsByLinkOrder() {
        val reconciler = StudioPlanLinksetReconciler(MinimalSession(), rezObjectTimeoutMs = 1_000L)

        val rootPrim = LocalScenePrim(localId = 1L, name = "Root", x = 10f, y = 10f, z = 25f, sx = 1f, sy = 1f, sz = 1f)
        val childB = LocalScenePrim(localId = 2L, name = "ChildB", x = 11f, y = 10f, z = 25f, sx = 1f, sy = 1f, sz = 1f, parentId = 1L, linkOrder = 2)
        val childA = LocalScenePrim(localId = 3L, name = "ChildA", x = 12f, y = 10f, z = 25f, sx = 1f, sy = 1f, sz = 1f, parentId = 1L, linkOrder = 1)

        val items = listOf(
            StudioBuildReconcileItem(
                prim = childB,
                kind = StudioBuildReconcileActionKind.UPDATE_IN_PLACE,
                existingLocalId = 200L,
                existingFullId = UUID.randomUUID(),
                targetPosition = Vec3(11f, 10f, 25f),
                targetRotation = Quat.IDENTITY,
                projectPropertyHash = "hash-child",
            ),
            StudioBuildReconcileItem(
                prim = rootPrim,
                kind = StudioBuildReconcileActionKind.UPDATE_IN_PLACE,
                existingLocalId = 100L,
                existingFullId = UUID.randomUUID(),
                targetPosition = Vec3(10f, 10f, 25f),
                targetRotation = Quat.IDENTITY,
                projectPropertyHash = "hash-root",
            ),
        )
        val ordered = reconciler.orderPhase3Items(items, StudioBuildConflictResolution.OVERWRITE_REMOTE)
        assertEquals(listOf(1L, 2L), ordered.map { it.prim.localId })

        val groups = reconciler.buildLinksetGroups(
            prims = listOf(childB, rootPrim, childA),
            liveLocalIdsByProjectPrim = mapOf(1L to 100L, 2L to 200L, 3L to 300L),
        )
        assertEquals(1, groups.size)
        assertEquals(listOf(100L, 300L, 200L), groups.single())
    }

    @Test
    fun linksetReconcilerBlocksDeletingLinkedPrims() {
        val session = MinimalSession()
        session.emitObject(localId = 50L)
        session.emitObject(localId = 51L, parent = 50L)
        session.emitObject(localId = 52L)

        val reconciler = StudioPlanLinksetReconciler(session, rezObjectTimeoutMs = 1_000L)
        assertFalse("Root with linked child must not be deleted", reconciler.isPrimSafeToDelete(50L, emptySet()))
        assertFalse("Child with parent must not be deleted", reconciler.isPrimSafeToDelete(51L, emptySet()))
        assertTrue("Detached prim is safe to delete", reconciler.isPrimSafeToDelete(52L, emptySet()))
    }

    @Test
    fun primPropertyApplierFetchesGridBasePbrMaterialMergesOverrideAndDeduplicatesAcrossPrims() = runBlocking {
        val gridMatId = UUID.fromString("aaaaaaaa-1000-4000-8000-000000000001")
        val baseColorTex = UUID.fromString("bbbbbbbb-1000-4000-8000-000000000001")
        val normalTex = UUID.fromString("bbbbbbbb-1000-4000-8000-000000000002")
        val packedOrmTex = UUID.fromString("bbbbbbbb-1000-4000-8000-000000000003")
        val transmissionTex = UUID.fromString("bbbbbbbb-1000-4000-8000-000000000004")
        val baseColorXform = TextureTransform(offsetU = 0.25f, offsetV = 0.5f, scaleU = 2f, scaleV = 2f, rotation = 0.1f)
        val ormXform = TextureTransform(offsetU = 0.1f, offsetV = 0.2f, scaleU = 1.5f, scaleV = 1.5f, rotation = 0f)
        val gridBase = GltfMaterial(
            baseColor = floatArrayOf(0.8f, 0.6f, 0.4f, 1f),
            metallicFactor = 0.7f,
            roughnessFactor = 0.9f,
            normalScale = 0.8f,
            occlusionStrength = 0.65f,
            clearcoatFactor = 0.5f,
            clearcoatRoughnessFactor = 0.25f,
            sheenColorFactor = floatArrayOf(0.4f, 0.5f, 0.6f),
            sheenRoughnessFactor = 0.35f,
            transmissionFactor = 0.45f,
            transmissionTextureId = transmissionTex,
            textures = mapOf(
                TextureSlot.BASE_COLOR to baseColorTex,
                TextureSlot.NORMAL to normalTex,
                TextureSlot.METALLIC_ROUGHNESS to packedOrmTex,
                TextureSlot.OCCLUSION to packedOrmTex,
            ),
            transforms = mapOf(
                TextureSlot.BASE_COLOR to baseColorXform,
                TextureSlot.METALLIC_ROUGHNESS to ormXform,
                TextureSlot.OCCLUSION to ormXform,
            ),
        )
        val session = MinimalSession(
            initialCapabilities = mapOf(
                StudioPlanRezSession.CAP_MODIFY_MATERIAL_PARAMS to "https://cap.invalid/ModifyMaterialParams",
            ),
            gridPbrMaterials = mapOf(gridMatId to gridBase),
        )
        val applier = StudioPlanPrimPropertyApplier(session)
        val pendingMaterials = PendingMaterialBatches()

        val prim1 = LocalScenePrim(
            localId = 1L,
            name = "GridMatPrim1",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            materialIds = listOf(gridMatId, gridMatId),
            faceMaterialOverrides = mapOf(
                0 to MaterialOverride(
                    roughnessFactor = 0.2f,
                    transforms = mapOf(
                        TextureSlot.BASE_COLOR to TextureTransformOverride(scaleU = 3f),
                    ),
                ),
                1 to MaterialOverride(metallicFactor = 0.15f),
            ),
        )
        val prim2 = LocalScenePrim(
            localId = 2L,
            name = "GridMatPrim2",
            x = 130f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            materialIds = listOf(gridMatId),
            faceMaterialOverrides = mapOf(
                0 to MaterialOverride(roughnessFactor = 0.3f),
            ),
        )

        val result1 = applier.applyPrimProperties(
            localId = 101L,
            fullId = UUID(0L, 101L),
            prim = prim1,
            targetPosition = Vec3(128f, 128f, 25f),
            targetRotation = Quat.IDENTITY,
            promotedTextureMap = emptyMap(),
            promotedMaterialMap = emptyMap(),
            bundledTextureIds = emptySet(),
            bundledMaterialIds = emptySet(),
            projectPbrMaterials = emptyMap(),
            isInPlaceUpdate = false,
            pendingMaterials = pendingMaterials,
        )
        val result2 = applier.applyPrimProperties(
            localId = 102L,
            fullId = UUID(0L, 102L),
            prim = prim2,
            targetPosition = Vec3(130f, 128f, 25f),
            targetRotation = Quat.IDENTITY,
            promotedTextureMap = emptyMap(),
            promotedMaterialMap = emptyMap(),
            bundledTextureIds = emptySet(),
            bundledMaterialIds = emptySet(),
            projectPbrMaterials = emptyMap(),
            isInPlaceUpdate = false,
            pendingMaterials = pendingMaterials,
        )

        assertTrue(result1.immediatePropertiesApplied)
        assertTrue(result1.hasDeferredMaterials)
        assertTrue(result2.immediatePropertiesApplied)
        assertTrue(result2.hasDeferredMaterials)
        assertEquals(
            "Expected unique grid base material UUID to be fetched once across prims and faces",
            listOf(gridMatId),
            session.fetchedMaterialIds,
        )
        assertEquals(3, pendingMaterials.pbrOverrides.size)

        val mergedFace0 = GltfMaterial.parseGltf(pendingMaterials.pbrOverrides[0].material.toGltfJson())
        assertEquals(0.2f, mergedFace0.roughnessFactor, 1e-5f)
        assertEquals(0.7f, mergedFace0.metallicFactor, 1e-5f)
        assertArrayEquals(floatArrayOf(0.8f, 0.6f, 0.4f, 1f), mergedFace0.baseColor, 1e-5f)
        assertEquals(baseColorTex, mergedFace0.textures[TextureSlot.BASE_COLOR])
        assertEquals(normalTex, mergedFace0.textures[TextureSlot.NORMAL])
        assertEquals(packedOrmTex, mergedFace0.textures[TextureSlot.METALLIC_ROUGHNESS])
        assertEquals(packedOrmTex, mergedFace0.textures[TextureSlot.OCCLUSION])
        assertEquals(0.8f, mergedFace0.normalScale, 1e-5f)
        assertEquals(0.65f, mergedFace0.occlusionStrength, 1e-5f)
        assertEquals(0.5f, mergedFace0.clearcoatFactor, 1e-5f)
        assertEquals(0.25f, mergedFace0.clearcoatRoughnessFactor, 1e-5f)
        assertArrayEquals(floatArrayOf(0.4f, 0.5f, 0.6f), mergedFace0.sheenColorFactor, 1e-5f)
        assertEquals(0.35f, mergedFace0.sheenRoughnessFactor, 1e-5f)
        assertEquals(0.45f, mergedFace0.transmissionFactor, 1e-5f)
        assertEquals(transmissionTex, mergedFace0.transmissionTextureId)
        val mergedBaseXform = requireNotNull(mergedFace0.transforms[TextureSlot.BASE_COLOR])
        assertEquals(3f, mergedBaseXform.scaleU, 1e-5f)
        assertEquals(2f, mergedBaseXform.scaleV, 1e-5f)
        assertEquals(0.25f, mergedBaseXform.offsetU, 1e-5f)
        assertEquals(0.5f, mergedBaseXform.offsetV, 1e-5f)
        assertEquals(ormXform, mergedFace0.transforms[TextureSlot.OCCLUSION])
    }

    @Test
    fun primPropertyApplierFetchesGridBasePbrMaterialAndPreservesUntouchedFields() = runTest {
        val gridBaseMatId = UUID.fromString("10000000-1111-4111-8111-000000000001")
        val albedoTex = UUID.fromString("20000000-1111-4111-8111-000000000001")
        val normalTex = UUID.fromString("20000000-1111-4111-8111-000000000002")
        val ormTex = UUID.fromString("20000000-1111-4111-8111-000000000003")
        val clearcoatTex = UUID.fromString("20000000-1111-4111-8111-000000000004")
        val baseColorXform = TextureTransform(offsetU = 0.1f, offsetV = 0.2f, scaleU = 2f, scaleV = 3f, rotation = 0.25f)
        val ormXform = TextureTransform(offsetU = 0.05f, offsetV = 0.05f, scaleU = 1.5f, scaleV = 1.5f)
        val gridBaseMaterial = GltfMaterial(
            baseColor = floatArrayOf(0.8f, 0.7f, 0.6f, 1f),
            metallicFactor = 0.9f,
            roughnessFactor = 0.4f,
            emissive = floatArrayOf(0.1f, 0.2f, 0.3f),
            normalScale = 0.75f,
            occlusionStrength = 0.85f,
            textures = mapOf(
                TextureSlot.BASE_COLOR to albedoTex,
                TextureSlot.NORMAL to normalTex,
                TextureSlot.METALLIC_ROUGHNESS to ormTex,
                TextureSlot.OCCLUSION to ormTex,
                TextureSlot.CLEARCOAT to clearcoatTex,
            ),
            transforms = mapOf(
                TextureSlot.BASE_COLOR to baseColorXform,
                TextureSlot.METALLIC_ROUGHNESS to ormXform,
                TextureSlot.OCCLUSION to ormXform,
            ),
            clearcoatFactor = 0.6f,
            clearcoatRoughnessFactor = 0.15f,
            ior = 1.6f,
        )

        val session = MinimalSession().apply {
            capabilities.value = mapOf(
                StudioPlanRezSession.CAP_MODIFY_MATERIAL_PARAMS to "https://cap.invalid/ModifyMaterialParams",
            )
            onFetchBasePbrMaterial = { id -> if (id == gridBaseMatId) gridBaseMaterial else null }
        }
        val applier = StudioPlanPrimPropertyApplier(session)
        val pending = PendingMaterialBatches()
        val fullId = UUID.fromString("30000000-1111-4111-8111-000000000001")
        val prim = LocalScenePrim(
            localId = 1L,
            name = "GridMatPrim",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            materialIds = listOf(gridBaseMatId),
            faceMaterialOverrides = mapOf(
                0 to MaterialOverride(
                    roughnessFactor = 0.12f,
                    transforms = mapOf(
                        TextureSlot.BASE_COLOR to TextureTransformOverride(offsetU = 0.25f),
                    ),
                ),
            ),
        )

        val result = applier.applyPrimProperties(
            localId = 101L,
            fullId = fullId,
            prim = prim,
            targetPosition = Vec3(128f, 128f, 25f),
            targetRotation = Quat.IDENTITY,
            promotedTextureMap = emptyMap(),
            promotedMaterialMap = emptyMap(),
            bundledTextureIds = emptySet(),
            bundledMaterialIds = emptySet(),
            projectPbrMaterials = emptyMap(),
            isInPlaceUpdate = false,
            pendingMaterials = pending,
        )

        assertTrue(result.immediatePropertiesApplied)
        assertTrue(result.hasDeferredMaterials)
        assertEquals(listOf(gridBaseMatId), session.fetchedMaterialIds)
        assertEquals(1, pending.pbrOverrides.size)

        val merged = pending.pbrOverrides.single().material
        assertEquals(0.12f, merged.roughnessFactor, 1e-5f)
        assertEquals(0.9f, merged.metallicFactor, 1e-5f)
        assertArrayEquals(floatArrayOf(0.8f, 0.7f, 0.6f, 1f), merged.baseColor, 1e-5f)
        assertArrayEquals(floatArrayOf(0.1f, 0.2f, 0.3f), merged.emissive, 1e-5f)
        assertEquals(albedoTex, merged.textures[TextureSlot.BASE_COLOR])
        assertEquals(normalTex, merged.textures[TextureSlot.NORMAL])
        assertEquals(ormTex, merged.textures[TextureSlot.METALLIC_ROUGHNESS])
        assertEquals(ormTex, merged.textures[TextureSlot.OCCLUSION])
        assertEquals(clearcoatTex, merged.textures[TextureSlot.CLEARCOAT])
        assertEquals(0.6f, merged.clearcoatFactor, 1e-5f)
        assertEquals(0.15f, merged.clearcoatRoughnessFactor, 1e-5f)
        assertEquals(1.6f, merged.ior, 1e-5f)
        val mergedBaseXform = requireNotNull(merged.transforms[TextureSlot.BASE_COLOR])
        assertEquals(0.25f, mergedBaseXform.offsetU, 1e-5f)
        assertEquals(0.2f, mergedBaseXform.offsetV, 1e-5f)
        assertEquals(2f, mergedBaseXform.scaleU, 1e-5f)
        assertEquals(3f, mergedBaseXform.scaleV, 1e-5f)
        assertEquals(0.25f, mergedBaseXform.rotation, 1e-5f)
    }

    @Test
    fun primPropertyApplierDeduplicatesGridBaseMaterialLookupsAcrossFacesAndPrims() = runTest {
        val sharedGridMatId = UUID.fromString("10000000-2222-4222-8222-000000000001")
        val missingGridMatId = UUID.fromString("10000000-2222-4222-8222-000000000002")
        val sharedBase = GltfMaterial(
            baseColor = floatArrayOf(0.2f, 0.4f, 0.8f, 1f),
            metallicFactor = 0.8f,
        )
        val session = MinimalSession().apply {
            capabilities.value = mapOf(
                StudioPlanRezSession.CAP_MODIFY_MATERIAL_PARAMS to "https://cap.invalid/ModifyMaterialParams",
            )
            onFetchBasePbrMaterial = { id -> if (id == sharedGridMatId) sharedBase else null }
        }
        val applier = StudioPlanPrimPropertyApplier(session)
        val pending = PendingMaterialBatches()

        val prim1 = LocalScenePrim(
            localId = 1L,
            name = "Prim1",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            materialIds = listOf(sharedGridMatId, sharedGridMatId, missingGridMatId),
            faceMaterialOverrides = mapOf(
                0 to MaterialOverride(roughnessFactor = 0.2f),
                1 to MaterialOverride(roughnessFactor = 0.5f),
                2 to MaterialOverride(roughnessFactor = 0.7f),
            ),
        )
        val prim2 = LocalScenePrim(
            localId = 2L,
            name = "Prim2",
            x = 129f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            materialIds = listOf(sharedGridMatId, missingGridMatId),
            faceMaterialOverrides = mapOf(
                0 to MaterialOverride(roughnessFactor = 0.3f),
                1 to MaterialOverride(roughnessFactor = 0.9f),
            ),
        )

        val result1 = applier.applyPrimProperties(
            localId = 201L,
            fullId = UUID.fromString("30000000-2222-4222-8222-000000000001"),
            prim = prim1,
            targetPosition = Vec3(128f, 128f, 25f),
            targetRotation = Quat.IDENTITY,
            promotedTextureMap = emptyMap(),
            promotedMaterialMap = emptyMap(),
            bundledTextureIds = emptySet(),
            bundledMaterialIds = emptySet(),
            projectPbrMaterials = emptyMap(),
            isInPlaceUpdate = false,
            pendingMaterials = pending,
        )
        val result2 = applier.applyPrimProperties(
            localId = 202L,
            fullId = UUID.fromString("30000000-2222-4222-8222-000000000002"),
            prim = prim2,
            targetPosition = Vec3(129f, 128f, 25f),
            targetRotation = Quat.IDENTITY,
            promotedTextureMap = emptyMap(),
            promotedMaterialMap = emptyMap(),
            bundledTextureIds = emptySet(),
            bundledMaterialIds = emptySet(),
            projectPbrMaterials = emptyMap(),
            isInPlaceUpdate = false,
            pendingMaterials = pending,
        )

        assertFalse("Prim 1 had a missing grid base material", result1.immediatePropertiesApplied)
        assertFalse("Prim 2 had a missing grid base material", result2.immediatePropertiesApplied)
        assertEquals(
            "Each unique grid material UUID must be fetched at most once per pass",
            listOf(sharedGridMatId, missingGridMatId),
            session.fetchedMaterialIds,
        )
        assertEquals(
            "Only the 3 faces whose grid base material loaded should be queued",
            3,
            pending.pbrOverrides.size,
        )
    }

    @Test
    fun primPropertyApplierSkipsOverrideAndMarksIncompleteWhenGridBaseMaterialLookupReturnsNull() = runBlocking {
        val unreachableGridMatId = UUID.fromString("aaaaaaaa-2000-4000-8000-000000000001")
        val session = MinimalSession(
            initialCapabilities = mapOf(
                StudioPlanRezSession.CAP_MODIFY_MATERIAL_PARAMS to "https://cap.invalid/ModifyMaterialParams",
            ),
            gridPbrMaterials = emptyMap(),
        )
        val applier = StudioPlanPrimPropertyApplier(session)
        val pendingMaterials = PendingMaterialBatches()

        val prim = LocalScenePrim(
            localId = 10L,
            name = "MissingGridBasePrim",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            materialIds = listOf(unreachableGridMatId, unreachableGridMatId),
            faceMaterialOverrides = mapOf(
                0 to MaterialOverride(roughnessFactor = 0.25f),
                1 to MaterialOverride(metallicFactor = 0.8f),
            ),
        )

        val result = applier.applyPrimProperties(
            localId = 201L,
            fullId = UUID(0L, 201L),
            prim = prim,
            targetPosition = Vec3(128f, 128f, 25f),
            targetRotation = Quat.IDENTITY,
            promotedTextureMap = emptyMap(),
            promotedMaterialMap = emptyMap(),
            bundledTextureIds = emptySet(),
            bundledMaterialIds = emptySet(),
            projectPbrMaterials = emptyMap(),
            isInPlaceUpdate = false,
            pendingMaterials = pendingMaterials,
        )

        assertFalse(
            "Expected prim apply to be reported incomplete when grid base material lookup returns null",
            result.immediatePropertiesApplied,
        )
        assertTrue(
            "Must not queue default-white PendingPbrOverride when grid base material lookup fails",
            pendingMaterials.pbrOverrides.isEmpty(),
        )
        assertEquals(
            "Expected failed grid base material lookup to be deduplicated within the pass",
            listOf(unreachableGridMatId),
            session.fetchedMaterialIds,
        )
    }

    @Test
    fun primPropertyApplierSkipsDestructiveOverrideAndMarksIncompleteWhenGridBaseMaterialFails() = runTest {
        val missingGridMatId = UUID.fromString("10000000-3333-4333-8333-000000000001")
        val session = MinimalSession().apply {
            capabilities.value = mapOf(
                StudioPlanRezSession.CAP_MODIFY_MATERIAL_PARAMS to "https://cap.invalid/ModifyMaterialParams",
            )
            onFetchBasePbrMaterial = { null }
        }
        val applier = StudioPlanPrimPropertyApplier(session)
        val pending = PendingMaterialBatches()
        val prim = LocalScenePrim(
            localId = 1L,
            name = "MissingGridMatPrim",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            materialIds = listOf(missingGridMatId),
            faceMaterialOverrides = mapOf(
                0 to MaterialOverride(roughnessFactor = 0.25f),
            ),
        )

        val result = applier.applyPrimProperties(
            localId = 301L,
            fullId = UUID.fromString("30000000-3333-4333-8333-000000000001"),
            prim = prim,
            targetPosition = Vec3(128f, 128f, 25f),
            targetRotation = Quat.IDENTITY,
            promotedTextureMap = emptyMap(),
            promotedMaterialMap = emptyMap(),
            bundledTextureIds = emptySet(),
            bundledMaterialIds = emptySet(),
            projectPbrMaterials = emptyMap(),
            isInPlaceUpdate = false,
            pendingMaterials = pending,
        )

        assertFalse("Prim must be reported as not fully applied when grid base material fetch fails", result.immediatePropertiesApplied)
        assertEquals(listOf(missingGridMatId), session.fetchedMaterialIds)
        assertTrue("Must not queue a default-white override when grid base material fails to load", pending.pbrOverrides.isEmpty())
    }

    @Test
    fun primPropertyApplierResolvesBundledProjectPbrMaterialsLocallyWithoutFetching() = runTest {
        val bundledMatId = UUID.fromString("10000000-4444-4444-8444-000000000001")
        val bundledTexId = UUID.fromString("20000000-4444-4444-8444-000000000001")
        val bundledMat = GltfMaterial(
            baseColor = floatArrayOf(0.1f, 0.9f, 0.2f, 1f),
            metallicFactor = 0.7f,
            textures = mapOf(TextureSlot.BASE_COLOR to bundledTexId),
        )
        val session = MinimalSession().apply {
            capabilities.value = mapOf(
                StudioPlanRezSession.CAP_MODIFY_MATERIAL_PARAMS to "https://cap.invalid/ModifyMaterialParams",
            )
            onFetchBasePbrMaterial = { error("Bundled projectPbrMaterials must not trigger grid fetch") }
        }
        val applier = StudioPlanPrimPropertyApplier(session)
        val pending = PendingMaterialBatches()
        val prim = LocalScenePrim(
            localId = 1L,
            name = "BundledPrim",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            materialIds = listOf(bundledMatId),
            faceMaterialOverrides = mapOf(
                0 to MaterialOverride(roughnessFactor = 0.3f),
            ),
        )

        val result = applier.applyPrimProperties(
            localId = 401L,
            fullId = UUID.fromString("30000000-4444-4444-8444-000000000001"),
            prim = prim,
            targetPosition = Vec3(128f, 128f, 25f),
            targetRotation = Quat.IDENTITY,
            promotedTextureMap = emptyMap(),
            promotedMaterialMap = emptyMap(),
            bundledTextureIds = emptySet(),
            bundledMaterialIds = setOf(bundledMatId),
            projectPbrMaterials = mapOf(bundledMatId to bundledMat),
            isInPlaceUpdate = false,
            pendingMaterials = pending,
        )

        assertTrue(result.immediatePropertiesApplied)
        assertTrue(result.hasDeferredMaterials)
        assertTrue(session.fetchedMaterialIds.isEmpty())
        assertEquals(1, pending.pbrOverrides.size)
        val merged = pending.pbrOverrides.single().material
        assertEquals(0.3f, merged.roughnessFactor, 1e-5f)
        assertEquals(0.7f, merged.metallicFactor, 1e-5f)
        assertEquals(bundledTexId, merged.textures[TextureSlot.BASE_COLOR])
    }

    @Test
    fun primPropertyApplierDoesNotFetchSentinelOrMissingBaseMaterialIds() = runTest {
        val session = MinimalSession().apply {
            capabilities.value = mapOf(
                StudioPlanRezSession.CAP_MODIFY_MATERIAL_PARAMS to "https://cap.invalid/ModifyMaterialParams",
            )
            onFetchBasePbrMaterial = { id -> error("Sentinel/missing material UUID $id must not trigger grid fetch") }
        }
        val applier = StudioPlanPrimPropertyApplier(session)
        val pending = PendingMaterialBatches()
        val prim = LocalScenePrim(
            localId = 1L,
            name = "SentinelPrim",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            materialIds = listOf(
                Llsd.NIL_UUID,
                FaceAppearance.BLANK_ID,
                AvatarTextureSlots.IMG_INVISIBLE,
                AvatarTextureSlots.BOM_HEAD,
            ),
            faceMaterialOverrides = mapOf(
                0 to MaterialOverride(roughnessFactor = 0.2f),
                1 to MaterialOverride(roughnessFactor = 0.3f),
                2 to MaterialOverride(roughnessFactor = 0.4f),
                3 to MaterialOverride(roughnessFactor = 0.5f),
                4 to MaterialOverride(roughnessFactor = 0.6f), // no base material ID at index 4
            ),
        )

        val result = applier.applyPrimProperties(
            localId = 501L,
            fullId = UUID.fromString("30000000-5555-4555-8555-000000000001"),
            prim = prim,
            targetPosition = Vec3(128f, 128f, 25f),
            targetRotation = Quat.IDENTITY,
            promotedTextureMap = emptyMap(),
            promotedMaterialMap = emptyMap(),
            bundledTextureIds = emptySet(),
            bundledMaterialIds = emptySet(),
            projectPbrMaterials = emptyMap(),
            isInPlaceUpdate = false,
            pendingMaterials = pending,
        )

        assertTrue(result.immediatePropertiesApplied)
        assertTrue(result.hasDeferredMaterials)
        assertTrue("No network fetches should occur for sentinel or missing base material IDs", session.fetchedMaterialIds.isEmpty())
        assertEquals(5, pending.pbrOverrides.size)
        assertEquals(listOf(0.2f, 0.3f, 0.4f, 0.5f, 0.6f), pending.pbrOverrides.map { it.material.roughnessFactor })
    }

    @Test
    fun viewerSessionStudioPlanAdapterUsesMaterialFetcherPeekAndRequest() = runTest {
        val gridMatId = UUID.fromString("dddddddd-1000-4000-8000-000000000001")
        val missingMatId = UUID.fromString("dddddddd-1000-4000-8000-000000000002")
        val baseTexId = UUID.fromString("dddddddd-2000-4000-8000-000000000001")
        val gridMaterial = GltfMaterial(
            metallicFactor = 0.42f,
            roughnessFactor = 0.68f,
            textures = mapOf(TextureSlot.BASE_COLOR to baseTexId),
        )
        val httpFetchCount = AtomicInteger(0)
        val fakeHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val _ = httpFetchCount.incrementAndGet()
                return if (url.contains(gridMatId.toString())) {
                    HttpResponse(200, gridMaterial.encodeAsset())
                } else {
                    HttpResponse(404, ByteArray(0))
                }
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(405, ByteArray(0))
        }
        val fetcher = MaterialFetcher(
            http = fakeHttp,
            scope = backgroundScope,
            capability = { "http://sim.test/cap/viewer-asset" },
        )
        val viewerSession = createTestViewerSession(http = fakeHttp, scope = backgroundScope)
        val adapter = ViewerSessionStudioPlanAdapter(viewerSession, materialFetcher = fetcher)

        val first = adapter.fetchBasePbrMaterial(gridMatId)
        assertNotNull(first)
        assertEquals(0.42f, first!!.metallicFactor, 1e-5f)
        assertEquals(0.68f, first.roughnessFactor, 1e-5f)
        assertEquals(baseTexId, first.textures[TextureSlot.BASE_COLOR])
        assertEquals(1, httpFetchCount.get())

        // Cached hit via MaterialFetcher.peek incurs zero extra network requests.
        val second = adapter.fetchBasePbrMaterial(gridMatId)
        assertNotNull(second)
        assertEquals(1, httpFetchCount.get())

        // Unreachable grid material returns null cleanly.
        assertNull(adapter.fetchBasePbrMaterial(missingMatId))
        assertEquals(2, httpFetchCount.get())
    }

    @Test
    fun viewerSessionAdapterFetchesBaseMaterialViaMaterialFetcherAndUsesPeekCache() = runTest {
        val matId = UUID.fromString("10000000-6666-4666-8666-000000000001")
        val missingId = UUID.fromString("10000000-6666-4666-8666-000000000002")
        val albedoId = UUID.fromString("20000000-6666-4666-8666-000000000001")
        val gltfJson = GltfMaterial(
            metallicFactor = 0.65f,
            roughnessFactor = 0.35f,
            textures = mapOf(TextureSlot.BASE_COLOR to albedoId),
        ).toGltfJson()
        val envelopeBytes = "{'version':'1.1','type':'GLTF 2.0','data':'$gltfJson'}".toByteArray(Charsets.UTF_8)

        var httpCalls = 0
        val fakeHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                httpCalls += 1
                val requestedId = UUID.fromString(url.substringAfter("material_id=").substringBefore('&'))
                return if (requestedId == matId) {
                    HttpResponse(200, envelopeBytes)
                } else {
                    HttpResponse(404, ByteArray(0))
                }
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(405, ByteArray(0))
        }

        val fetchScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewerSession = ViewerSession(fakeHttp, fetchScope, logoutTimeoutMs = 100L)
        try {
            val fetcher = MaterialFetcher(
                http = fakeHttp,
                scope = fetchScope,
                capability = { "https://sim.example.test/cap/ViewerAsset" },
            )
            val adapter = ViewerSessionStudioPlanAdapter(
                session = viewerSession,
                materialFetcher = fetcher,
            )

            // Cache miss -> downloads once via MaterialFetcher.request.
            val first = adapter.fetchBasePbrMaterial(matId)
            assertNotNull(first)
            assertEquals(0.65f, first!!.metallicFactor, 1e-5f)
            assertEquals(albedoId, first.textures[TextureSlot.BASE_COLOR])
            assertEquals(1, httpCalls)

            // Cache hit -> served via MaterialFetcher.peek with zero extra HTTP requests.
            val second = adapter.fetchBasePbrMaterial(matId)
            assertNotNull(second)
            assertEquals(1, httpCalls)

            // Missing asset -> returns null cleanly.
            assertNull(adapter.fetchBasePbrMaterial(missingId))
            assertEquals(2, httpCalls)

            // Sentinel UUID -> returns null with zero HTTP requests.
            assertNull(adapter.fetchBasePbrMaterial(Llsd.NIL_UUID))
            assertEquals(2, httpCalls)
        } finally {
            fetchScope.cancel()
        }
    }

    @Test
    fun assetUploaderFailsClosedWithoutQuotesOrApprovedFeeCap() = runTest {
        var textureUploadCalls = 0
        var materialUploadCalls = 0
        val session = object : StudioPlanRezSession by MinimalSession() {
            override suspend fun uploadTexture(
                name: String,
                imageBytes: ByteArray,
                description: String,
                quote: AssetUploadQuote?,
            ): UploadedAssetResult {
                textureUploadCalls += 1
                return UploadedAssetResult(
                    assetId = UUID.randomUUID(),
                    inventoryItemId = UUID.randomUUID(),
                    folderId = UUID.randomUUID(),
                )
            }

            override suspend fun uploadMaterialAsset(
                name: String,
                gltfMaterialBytes: ByteArray,
                description: String,
                quote: AssetUploadQuote?,
            ): UploadedAssetResult {
                materialUploadCalls += 1
                return UploadedAssetResult(
                    assetId = UUID.randomUUID(),
                    inventoryItemId = UUID.randomUUID(),
                    folderId = UUID.randomUUID(),
                )
            }
        }
        val uploader = StudioPlanAssetUploader(session, assetBatchConcurrency = 1)
        val texId = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111111")
        val matId = UUID.fromString("bbbbbbbb-2222-4222-8222-222222222222")
        val localTex = StudioPlanLocalTexture(
            localTextureId = texId,
            name = "Tex",
            imageBytes = byteArrayOf(1, 2, 3, 4),
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "uploader-guard", projectName = "Uploader Guard"),
            prims = listOf(LocalScenePrim(localId = 1L, name = "Box", x = 0f, y = 0f, z = 0f, sx = 1f, sy = 1f, sz = 1f)),
            pbrMaterials = mapOf(matId to GltfMaterial(metallicFactor = 0.2f, roughnessFactor = 0.8f)),
            assets = mapOf(
                texId to PfsBundledAsset(
                    id = texId,
                    extension = "png",
                    bytes = MinimalRgbaPngCodec.encodePng(ByteArray(4 * 4 * 4) { 0xFF.toByte() }, width = 4, height = 4),
                    kind = PfsAssetKind.TEXTURE,
                ),
            ),
        )
        val paidTexQuote = AssetUploadQuote(
            assetType = "texture",
            inventoryType = "texture",
            assetTypeCode = 0,
            invTypeCode = 0,
            folderId = UUID.randomUUID(),
            name = "Tex",
            description = "",
            nextOwnerMask = 581632,
            uploaderUrl = "https://sim.example/tex",
            uploadPrice = 10,
        )
        val paidMatQuote = AssetUploadQuote(
            assetType = "material",
            inventoryType = "material",
            assetTypeCode = 57,
            invTypeCode = 25,
            folderId = UUID.randomUUID(),
            name = "Mat",
            description = "",
            nextOwnerMask = 581632,
            uploaderUrl = "https://sim.example/mat",
            uploadPrice = 10,
        )
        val freeTexQuote = paidTexQuote.copy(uploadPrice = 0)

        // Empty queues pass without quotes or approval.
        assertNull(
            uploader.validateUploadQuotesAndFeeApproval(
                textureUploadQueue = emptyList(),
                materialUploadQueue = emptyList(),
                prequotedTextureUploads = emptyMap(),
                prequotedMaterialUploads = emptyMap(),
                approvedUploadFeeLinden = null,
            ),
        )

        // L$0 free quote passes without explicit paid fee approval.
        assertNull(
            uploader.validateUploadQuotesAndFeeApproval(
                textureUploadQueue = listOf(localTex),
                materialUploadQueue = emptyList(),
                prequotedTextureUploads = mapOf(texId to freeTexQuote),
                prequotedMaterialUploads = emptyMap(),
                approvedUploadFeeLinden = null,
            ),
        )

        // Missing quote blocks uploadTextures without calling session.uploadTexture.
        try {
            uploader.uploadTextures(
                project = project,
                textureUploadQueue = listOf(localTex),
                prequotedTextureUploads = emptyMap(),
                approvedUploadFeeLinden = 100,
                onBeforeUpload = {},
                onUploaded = { _, _, _ -> },
            )
            fail("Expected UploadFeeApprovalBlockedException when texture quote is missing")
        } catch (blocked: UploadFeeApprovalBlockedException) {
            assertEquals(StudioPlanPreflightBlocker.UploadFeeQuoteRequired(unquotedAssetCount = 1), blocked.blocker)
        }
        assertEquals(0, textureUploadCalls)

        // Quoted fee exceeding approved cap blocks uploadTextures without calling session.uploadTexture.
        try {
            uploader.uploadTextures(
                project = project,
                textureUploadQueue = listOf(localTex),
                prequotedTextureUploads = mapOf(texId to paidTexQuote),
                approvedUploadFeeLinden = 5,
                onBeforeUpload = {},
                onUploaded = { _, _, _ -> },
            )
            fail("Expected UploadFeeApprovalBlockedException when approved fee is below quoted total")
        } catch (blocked: UploadFeeApprovalBlockedException) {
            assertEquals(
                StudioPlanPreflightBlocker.UploadFeeApprovalRequired(quotedUploadFeeLinden = 10, approvedUploadFeeLinden = 5),
                blocked.blocker,
            )
        }
        assertEquals(0, textureUploadCalls)

        // Missing approval blocks uploadMaterials without calling session.uploadMaterialAsset.
        try {
            uploader.uploadMaterials(
                project = project,
                materialUploadQueue = listOf(matId),
                resolvedPbrMaterials = project.pbrMaterials,
                promotedTexturesSnapshot = emptyMap(),
                bundledTextureIds = setOf(texId),
                prequotedMaterialUploads = mapOf(matId to paidMatQuote),
                approvedUploadFeeLinden = null,
                onBeforeUpload = {},
                onUploaded = { _, _, _ -> },
            )
            fail("Expected UploadFeeApprovalBlockedException when material upload fee is unapproved")
        } catch (blocked: UploadFeeApprovalBlockedException) {
            assertEquals(
                StudioPlanPreflightBlocker.UploadFeeApprovalRequired(quotedUploadFeeLinden = 10, approvedUploadFeeLinden = null),
                blocked.blocker,
            )
        }
        assertEquals(0, materialUploadCalls)
    }

    @Test
    fun assetUploaderPrepareUploadsOffloadsTranscodingAndSupportsCacheClear() = runTest {
        val workerName = "collaborator-transcode-worker"
        val dispatcher = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, workerName).apply { isDaemon = true }
        }.asCoroutineDispatcher()
        try {
            val session = MinimalSession()
            val decodeThreads = Collections.synchronizedList(ArrayList<String>())
            val codec = object : LocalTexturePngCodec {
                override fun encodePng(rgbaBottomUp: ByteArray, width: Int, height: Int): ByteArray = MinimalRgbaPngCodec.encodePng(rgbaBottomUp, width, height)

                override fun decodePng(pngBytes: ByteArray, maxDimension: Int): DecodedLocalTextureRgba? {
                    val _ = decodeThreads.add(Thread.currentThread().name)
                    return MinimalRgbaPngCodec.decodePng(pngBytes, maxDimension)
                }
            }
            val uploader = StudioPlanAssetUploader(
                session = session,
                assetBatchConcurrency = 1,
                pngCodec = codec,
                transcodeDispatcher = dispatcher,
            )
            val texId = UUID.fromString("aaaaaaaa-3333-4333-8333-333333333333")
            val project = PrimforgeProject(
                manifest = PfsManifest(projectId = "uploader-transcode", projectName = "Uploader Transcode"),
                prims = listOf(
                    LocalScenePrim(
                        localId = 1L,
                        name = "TexturedBox",
                        x = 0f,
                        y = 0f,
                        z = 0f,
                        sx = 1f,
                        sy = 1f,
                        sz = 1f,
                        textures = TextureEntry(
                            default = FaceAppearance(texId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                            faces = emptyMap(),
                        ),
                    ),
                ),
                assets = mapOf(
                    texId to PfsBundledAsset(
                        id = texId,
                        extension = "png",
                        bytes = MinimalRgbaPngCodec.encodePng(ByteArray(4 * 4 * 4) { 0xFF.toByte() }, width = 4, height = 4),
                        kind = PfsAssetKind.TEXTURE,
                    ),
                ),
            )

            val first = uploader.prepareUploads(
                project = project,
                uploadBundledAssets = true,
                initialPromotedTextures = emptyMap(),
                initialPromotedMaterials = emptyMap(),
            )
            assertEquals(1, first.textureUploadQueue.size)
            assertEquals(listOf(workerName), decodeThreads.toList())

            // Cached on second prepareUploads without re-decoding.
            val second = uploader.prepareUploads(
                project = project,
                uploadBundledAssets = true,
                initialPromotedTextures = emptyMap(),
                initialPromotedMaterials = emptyMap(),
            )
            assertEquals(1, second.textureUploadQueue.size)
            assertEquals(listOf(workerName), decodeThreads.toList())

            // Evicting cache forces re-transcoding on transcodeDispatcher.
            uploader.clearTranscodedCache()
            val third = uploader.prepareUploads(
                project = project,
                uploadBundledAssets = true,
                initialPromotedTextures = emptyMap(),
                initialPromotedMaterials = emptyMap(),
            )
            assertEquals(1, third.textureUploadQueue.size)
            assertEquals(listOf(workerName, workerName), decodeThreads.toList())
        } finally {
            dispatcher.close()
        }
    }

    @Test
    fun linksetReconcilerOrdersPhase3ItemsByLiveDepthBeforeProjectDepthOnRootChildSwap() {
        val session = MinimalSession()
        // Live scene: 100L is the live root, 200L is its live child.
        session.emitObject(localId = 100L, parent = 0L, position = Vec3(128f, 128f, 25f))
        session.emitObject(localId = 200L, parent = 100L, position = Vec3(2f, 0f, 0f))

        val reconciler = StudioPlanLinksetReconciler(session, rezObjectTimeoutMs = 1_000L)

        // Project swaps roles: project prim 2 (live child 200L) is promoted to root;
        // project prim 1 (live root 100L) is demoted to child of prim 2.
        val demotedLiveRoot = LocalScenePrim(
            localId = 1L,
            name = "OldRoot",
            x = 129f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            parentId = 2L,
        )
        val promotedLiveChild = LocalScenePrim(
            localId = 2L,
            name = "NewRoot",
            x = 130f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            parentId = 0L,
        )

        val liveRootItem = StudioBuildReconcileItem(
            prim = demotedLiveRoot,
            kind = StudioBuildReconcileActionKind.UPDATE_IN_PLACE,
            existingLocalId = 100L,
            existingFullId = UUID(0x1234L, 100L),
            targetPosition = Vec3(129f, 128f, 25f),
            targetRotation = Quat.IDENTITY,
            projectPropertyHash = "hash-1",
        )
        val liveChildItem = StudioBuildReconcileItem(
            prim = promotedLiveChild,
            kind = StudioBuildReconcileActionKind.UPDATE_IN_PLACE,
            existingLocalId = 200L,
            existingFullId = UUID(0x1234L, 200L),
            targetPosition = Vec3(130f, 128f, 25f),
            targetRotation = Quat.IDENTITY,
            projectPropertyHash = "hash-2",
        )

        val orderedPromotedFirst = reconciler.orderPhase3Items(
            items = listOf(liveChildItem, liveRootItem),
            conflictResolution = StudioBuildConflictResolution.SKIP_CONFLICTS,
        )
        assertEquals(listOf(1L, 2L), orderedPromotedFirst.map { it.prim.localId })

        val orderedRootFirst = reconciler.orderPhase3Items(
            items = listOf(liveRootItem, liveChildItem),
            conflictResolution = StudioBuildConflictResolution.SKIP_CONFLICTS,
        )
        assertEquals(listOf(1L, 2L), orderedRootFirst.map { it.prim.localId })

        // Unchanged live child listed before updated live root must also be ordered after the live root.
        val unchangedChildItem = liveChildItem.copy(kind = StudioBuildReconcileActionKind.SKIP_UNCHANGED)
        val orderedWithSkippedChild = reconciler.orderPhase3Items(
            items = listOf(unchangedChildItem, liveRootItem),
            conflictResolution = StudioBuildConflictResolution.SKIP_CONFLICTS,
        )
        assertEquals(listOf(1L, 2L), orderedWithSkippedChild.map { it.prim.localId })
    }

    @Test
    fun primPropertyApplierResolveWireTransformUsesParentWorldOverrideBeforeSceneUpdate() {
        val session = MinimalSession()
        val staleParentPos = Vec3(100f, 100f, 25f)
        val staleParentRot = Quat.IDENTITY
        session.emitObject(localId = 10L, position = staleParentPos, rotation = staleParentRot)
        session.emitObject(localId = 11L, parent = 10L, position = Vec3(2f, 0f, 0f), rotation = Quat.IDENTITY)

        val updatedParentPos = Vec3(110f, 105f, 27f)
        val updatedParentRot = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2.0).toFloat())
        val childTargetWorldPos = Vec3(102f, 100f, 25f)
        val childTargetWorldRot = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 4.0).toFloat())

        val applier = StudioPlanPrimPropertyApplier(session)
        val (childWirePos, childWireRot) = applier.resolveWireTransform(
            localId = 11L,
            targetWorldPosition = childTargetWorldPos,
            targetWorldRotation = childTargetWorldRot,
            parentWorldTransformOverrides = mapOf(10L to (updatedParentPos to updatedParentRot)),
        )

        val reconstructedWorldPos = updatedParentPos + updatedParentRot.rotate(childWirePos)
        assertEquals(childTargetWorldPos.x, reconstructedWorldPos.x, 1e-3f)
        assertEquals(childTargetWorldPos.y, reconstructedWorldPos.y, 1e-3f)
        assertEquals(childTargetWorldPos.z, reconstructedWorldPos.z, 1e-3f)
        val reconstructedWorldRot = (updatedParentRot * childWireRot).normalized()
        val dot = reconstructedWorldRot.x * childTargetWorldRot.x +
            reconstructedWorldRot.y * childTargetWorldRot.y +
            reconstructedWorldRot.z * childTargetWorldRot.z +
            reconstructedWorldRot.w * childTargetWorldRot.w
        assertTrue("Expected reconstructed rotation to match target", kotlin.math.abs(dot) > 0.999f)
    }

    @Test
    fun linksetReconcilerDetectsChildOrderDivergenceInCollectDelinkIdsAndPlannedPhase4Work() {
        val session = MinimalSession()
        session.emitObject(localId = 100L, parent = 0L)
        session.emitObject(localId = 200L, parent = 100L)
        session.emitObject(localId = 300L, parent = 100L)

        val root = LocalScenePrim(localId = 1L, name = "Root", x = 10f, y = 10f, z = 25f, sx = 1f, sy = 1f, sz = 1f, parentId = 0L)
        val childA = LocalScenePrim(localId = 2L, name = "ChildA", x = 11f, y = 10f, z = 25f, sx = 1f, sy = 1f, sz = 1f, parentId = 1L, linkOrder = 1)
        val childB = LocalScenePrim(localId = 3L, name = "ChildB", x = 12f, y = 10f, z = 25f, sx = 1f, sy = 1f, sz = 1f, parentId = 1L, linkOrder = 2)

        val liveMap = mapOf(1L to 100L, 2L to 200L, 3L to 300L)
        val expectedIds = mapOf(
            100L to UUID(0x1234L, 100L),
            200L to UUID(0x1234L, 200L),
            300L to UUID(0x1234L, 300L),
        )
        val syncedRecords = mapOf(
            1L to StudioBuildSyncPrimRecord(
                localPrimId = 1L,
                gridFullId = UUID(0x1234L, 100L).toString(),
                lastGridLocalId = 100L,
                lastSyncedPropertyHash = "h1",
                isLinksetRoot = true,
                lastSyncedLinksetRootProjectId = 1L,
                lastSyncedLinkOrderIndex = 0,
            ),
            2L to StudioBuildSyncPrimRecord(
                localPrimId = 2L,
                gridFullId = UUID(0x1234L, 200L).toString(),
                lastGridLocalId = 200L,
                lastSyncedPropertyHash = "h2",
                isLinksetRoot = false,
                lastSyncedLinksetRootProjectId = 1L,
                lastSyncedLinkOrderIndex = 1,
            ),
            3L to StudioBuildSyncPrimRecord(
                localPrimId = 3L,
                gridFullId = UUID(0x1234L, 300L).toString(),
                lastGridLocalId = 300L,
                lastSyncedPropertyHash = "h3",
                isLinksetRoot = false,
                lastSyncedLinksetRootProjectId = 1L,
                lastSyncedLinkOrderIndex = 2,
            ),
        )

        val reconciler = StudioPlanLinksetReconciler(session, rezObjectTimeoutMs = 1_000L)

        // Matching order: no delink and no planned Phase 4 work.
        val matchingPrims = listOf(root, childA, childB)
        assertTrue(reconciler.collectDelinkIds(matchingPrims, liveMap, expectedIds, syncedRecords).isEmpty())
        val matchingPlan = StudioBuildReconcilePlan(
            projectId = "p",
            regionId = "r",
            anchorPosition = Vec3(10f, 10f, 25f),
            items = matchingPrims.map { prim ->
                val liveId = liveMap.getValue(prim.localId)
                StudioBuildReconcileItem(
                    prim = prim,
                    kind = StudioBuildReconcileActionKind.SKIP_UNCHANGED,
                    existingFullId = expectedIds.getValue(liveId),
                    existingLocalId = liveId,
                    targetPosition = Vec3(prim.x, prim.y, prim.z),
                    targetRotation = Quat.IDENTITY,
                    projectPropertyHash = "h",
                )
            },
        )
        assertFalse(reconciler.hasPlannedPhase4LinkWork(matchingPrims, matchingPlan, syncedRecords))

        // Swapped child linkOrder: both children must delink and Phase 4 work is planned.
        val swappedPrims = listOf(root, childA.copy(linkOrder = 2), childB.copy(linkOrder = 1))
        assertEquals(
            listOf(200L, 300L),
            reconciler.collectDelinkIds(swappedPrims, liveMap, expectedIds, syncedRecords),
        )
        val swappedPlan = matchingPlan.copy(
            items = swappedPrims.map { prim ->
                val liveId = liveMap.getValue(prim.localId)
                StudioBuildReconcileItem(
                    prim = prim,
                    kind = if (prim.localId == 1L) StudioBuildReconcileActionKind.SKIP_UNCHANGED else StudioBuildReconcileActionKind.UPDATE_IN_PLACE,
                    existingFullId = expectedIds.getValue(liveId),
                    existingLocalId = liveId,
                    targetPosition = Vec3(prim.x, prim.y, prim.z),
                    targetRotation = Quat.IDENTITY,
                    projectPropertyHash = "h-new",
                )
            },
        )
        assertTrue(reconciler.hasPlannedPhase4LinkWork(swappedPrims, swappedPlan, syncedRecords))
    }
}
