package app.linkpoint.core.scene

import app.linkpoint.core.image.LocalTextureRegistry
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
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PrimforgeProject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.UUID

class StudioPlanCollaboratorsTest {

    private class MinimalSession(
        override val scene: SceneStore = SceneStore(),
    ) : StudioPlanRezSession {
        override val state = MutableStateFlow(ConnectionState.CONNECTED)
        override val parcel = MutableStateFlow<ParcelInfo?>(null)
        override val region = MutableStateFlow<RegionInfo?>(null)
        override val agentPosition = MutableStateFlow<Vec3?>(Vec3(128f, 128f, 25f))
        override val activeGroupId = MutableStateFlow<UUID?>(null)
        override val groups = MutableStateFlow<List<GroupInfo>>(emptyList())
        override val localTextures = LocalTextureRegistry()
        override val capabilities = MutableStateFlow<Map<String, String>>(emptyMap())
        override val selfId: UUID = UUID.fromString("11111111-1111-1111-1111-111111111111")
        override val rlvaAllowsRez: Boolean = true
        override val rlvaAllowsEdit: Boolean = true
        override val objectProperties = MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>(emptyMap())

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
        val localTexture = StudioPlanLocalTexture(
            localTextureId = texId,
            name = "Tex",
            imageBytes = byteArrayOf(1, 2, 3, 4),
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "uploader-guard", projectName = "Uploader Guard"),
            prims = listOf(LocalScenePrim(localId = 1L, name = "Box", x = 0f, y = 0f, z = 0f, sx = 1f, sy = 1f, sz = 1f)),
            pbrMaterials = mapOf(matId to GltfMaterial(metallicFactor = 0.2f, roughnessFactor = 0.8f)),
            assets = mapOf(
                texId to PfsBundledAsset(id = texId, extension = "png", bytes = byteArrayOf(1, 2, 3, 4), kind = PfsAssetKind.TEXTURE),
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
                textureUploadQueue = listOf(localTexture),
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
                textureUploadQueue = listOf(localTexture),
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
                textureUploadQueue = listOf(localTexture),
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
}
