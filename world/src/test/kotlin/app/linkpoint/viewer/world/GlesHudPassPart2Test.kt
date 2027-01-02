package app.linkpoint.viewer.world

import android.opengl.GLES20
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.OverridePayload
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PlanarUvProjector
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.Sculpt
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesHudDrawCommand
import app.linkpoint.viewer.world.gles.GlesHudDrawPlanner
import app.linkpoint.viewer.world.gles.GlesHudDrawStateTracker
import app.linkpoint.viewer.world.gles.GlesHudFaceCandidate
import app.linkpoint.viewer.world.gles.GlesHudPass
import app.linkpoint.viewer.world.gles.GlesMeshBuffer
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderCatalogTestFixtures
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesTexture
import app.linkpoint.viewer.world.gles.GlesTextureCache
import app.linkpoint.viewer.world.gles.RealGlesHudDrawOps
import app.linkpoint.viewer.world.shared.PackedGlesMeshFace
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.SharedHudPassCoordinator
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

class GlesHudPassPart2Test : GlesHudPassTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun bomSentinelsAreFilteredInHudPreloadShouldEnqueuePreloadAndPlanAcrossAllElevenChannels() {
        val visibleTexId = UUID.randomUUID()
        val whiteTextureId = 555

        for (channel in AvatarTextureSlots.BOM_CHANNELS) {
            val legacyBomApp = faceApp(channel.sentinelUuid)
            val pbrBomBase = ResolvedPbr.resolve(null, null).copy(
                textures = mapOf(TextureSlot.BASE_COLOR to channel.sentinelUuid),
            )

            assertNull(
                "HUD preloadTextureId must filter legacy ${channel.label} BoM sentinel to null",
                GlesHudDrawPlanner.preloadTextureId(legacyBomApp),
            )
            assertNull(
                "HUD preloadTextureId must filter PBR ${channel.label} BoM sentinel to null",
                GlesHudDrawPlanner.preloadTextureId(faceApp(visibleTexId), pbr = pbrBomBase),
            )
            assertFalse(
                "HUD shouldEnqueuePreload must reject ${channel.label} BoM sentinel",
                GlesHudDrawPlanner.shouldEnqueuePreload(channel.sentinelUuid),
            )
        }

        val resolvedIds = ArrayList<UUID>()
        val candidates = AvatarTextureSlots.BOM_CHANNELS.mapIndexed { idx, channel ->
            GlesHudFaceCandidate(
                orderIndex = idx,
                viewZ = -0.01f * idx,
                modelMatrix = identityMatrix,
                mesh = "hud-bom-${channel.shortLabel}",
                appearance = faceApp(channel.sentinelUuid),
            )
        } + GlesHudFaceCandidate(
            orderIndex = 99,
            viewZ = 0f,
            modelMatrix = identityMatrix,
            mesh = "hud-regular",
            appearance = faceApp(visibleTexId),
        )

        val plan = GlesHudDrawPlanner.plan(
            candidates = candidates,
            whiteTextureId = whiteTextureId,
            resolveTexture = { id ->
                resolvedIds += id
                if (id == visibleTexId) GlesTexture(glId = 77, hasAlpha = false, width = 64, height = 64) else null
            },
        )

        assertEquals(
            "HUD plan must never pass BoM sentinels to resolveTexture",
            listOf(visibleTexId),
            resolvedIds,
        )
        assertEquals(
            "HUD BoM sentinel faces remain visible with whiteTextureId instead of being culled as invisible",
            AvatarTextureSlots.BOM_CHANNELS.size + 1,
            plan.opaque.size,
        )
        assertTrue(plan.blended.isEmpty())
        assertEquals(
            AvatarTextureSlots.BOM_CHANNELS.size,
            plan.opaque.count { it.glTextureId == whiteTextureId },
        )
        assertEquals(1, plan.opaque.count { it.glTextureId == 77 })
    }

    @Test
    fun uploadHudFacesKeysAndCachesPlanarPrimsWithPlanarKeyInSharedPool() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        val session = ViewerSession(stubHttp, scope)
        val meshes = MeshFetcher(stubHttp, scope, { null })
        val sculpts = SculptFetcher(stubHttp, scope, { null })
        val materials = MaterialFetcher(stubHttp, scope, { null })
        val texFetcher = TextureFetcher(stubHttp, scope, { null })
        val textures = GlesTextureCache(
            fetcher = texFetcher,
            isEs3 = true,
            sharedPool = pool,
            uploadOverride = { _, data ->
                GlesTexture(glId = 100, hasAlpha = data.hasAlpha, width = data.width, height = data.height)
            },
            deleteOverride = { _ -> },
            clockNs = { 1_000_000L },
        )
        val uploadedPacked = ArrayList<PackedGlesMeshFace>()
        val uploadedStatic = ArrayList<MeshFace>()
        val hudPass = GlesHudPass(
            session = session,
            meshes = meshes,
            sculpts = sculpts,
            textures = textures,
            isEs3 = true,
            sharedPool = pool,
            materialFetcher = materials,
            drawOps = RecordingHudDrawOps(),
            uniformUploader = RecordingUniformUploader(),
            drawMeshOverride = { _, _ -> },
            uploadPackedFace = { packed, _, _ ->
                uploadedPacked += packed
                GlesMeshBuffer(
                    vbo = 0,
                    ibo = 0,
                    indexCount = packed.indexCount,
                    indexType = 0,
                    vertexCount = packed.vertexCount,
                    faceIndex = packed.faceIndex,
                    isRigged = false,
                    boundsCenter = packed.boundsCenter,
                    boundsHalfExtents = packed.boundsHalfExtents,
                )
            },
            uploadStaticFace = { face, _, _ ->
                uploadedStatic += face
                GlesMeshBuffer(
                    vbo = 0,
                    ibo = 0,
                    indexCount = face.indices.size,
                    indexType = 0,
                    vertexCount = face.vertexCount,
                    faceIndex = face.faceIndex,
                    isRigged = false,
                    boundsCenter = Vec3.ZERO,
                    boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
                )
            },
        )
        try {
            hudPass.setViewport(1080, 1920)
            val program = createResolvedHudProgram()
            val texId = UUID.randomUUID()
            pool.putTexture(texId, sampleRgbaTexture())
            val _ = textures.get(texId, highPriority = true)

            val scale = Vec3(0.05f, 0.8f, 0.2f)
            val planarFaceApp = FaceAppearance(
                textureId = texId,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
                texGen = FaceAppearance.TEX_GEN_PLANAR,
            )
            val defaultFaceApp = planarFaceApp.copy(texGen = FaceAppearance.TEX_GEN_DEFAULT)
            val planarObj = SimObject(
                localId = 701L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = scale,
                params = PrimParams(),
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                textures = TextureEntry(default = planarFaceApp, faces = emptyMap()),
            )
            val defaultObj = planarObj.copy(
                localId = 702L,
                fullId = UUID.randomUUID(),
                textures = TextureEntry(default = defaultFaceApp, faces = emptyMap()),
            )
            session.scene.putForTest(planarObj)
            session.scene.putForTest(defaultObj)

            val planarKey = PlanarUvProjector.cacheKey(planarObj.textures, planarObj.scale)
            assertNotNull("Planar prim must produce a non-null PlanarUvCacheKey", planarKey)
            val sharedPlanarKey = SharedGeometryKey.Prim(planarObj.params, mirrorMask = 0, planarKey = planarKey)
            val sharedDefaultKey = SharedGeometryKey.Prim(defaultObj.params, mirrorMask = 0, planarKey = null)

            // 1. Pool miss while pinned stores and packs planar-projected faces under planarKey (not planarKey = null).
            pool.beginBackendSwapPin()
            val _ = hudPass.syncAndDraw(
                program = program,
                visibleHudIds = listOf(701L),
                transformFor = { HudLayoutTransform() },
                structuralVersion = session.scene.structuralVersion,
                hudStateRevision = 1L,
            )
            val cachedPlanar = pool.getGeometry(sharedPlanarKey)
            assertNotNull("Expected planar HUD prim to be cached under SharedGeometryKey.Prim with planarKey", cachedPlanar)
            assertNotNull("Expected packed GLES faces to be cached under planarKey", cachedPlanar!!.currentGlesPacked())
            assertNull("Planar HUD prim must not populate the planarKey=null entry", pool.getGeometry(sharedDefaultKey))
            assertTrue("Expected packed upload on pinned miss", uploadedPacked.isNotEmpty())
            assertTrue("Expected no unpinned static upload on pinned miss", uploadedStatic.isEmpty())

            val expectedPlanarFaces = PlanarUvProjector.applyIfNeeded(
                PrimVolume.build(planarObj.params).faces,
                planarObj.scale,
                planarObj.textures,
            )
            assertEquals(expectedPlanarFaces.size, cachedPlanar.faces.size)
            for (i in expectedPlanarFaces.indices) {
                for (j in expectedPlanarFaces[i].uvs.indices) {
                    assertEquals(expectedPlanarFaces[i].uvs[j], cachedPlanar.faces[i].uvs[j], 1e-5f)
                }
            }

            // 2. Subsequent sync after clearMembers hits the cached packed planarKey entry without rebuilding.
            uploadedPacked.clear()
            hudPass.clearMembers()
            val hitsBefore = pool.packedHits
            val _ = hudPass.syncAndDraw(
                program = program,
                visibleHudIds = listOf(701L),
                transformFor = { HudLayoutTransform() },
                structuralVersion = session.scene.structuralVersion,
                hudStateRevision = 2L,
            )
            assertEquals(hitsBefore + 1L, pool.packedHits)
            assertEquals(expectedPlanarFaces.size, uploadedPacked.size)

            // 3. Non-planar prim uses planarKey=null and preserves default UVs.
            val _ = hudPass.syncAndDraw(
                program = program,
                visibleHudIds = listOf(702L),
                transformFor = { HudLayoutTransform() },
                structuralVersion = session.scene.structuralVersion,
                hudStateRevision = 3L,
            )
            val cachedDefault = pool.getGeometry(sharedDefaultKey)
            assertNotNull("Non-planar HUD prim must cache under planarKey=null", cachedDefault)
            val rawFaces = PrimVolume.build(defaultObj.params).faces
            assertEquals(rawFaces.size, cachedDefault!!.faces.size)
            for (i in rawFaces.indices) {
                for (j in rawFaces[i].uvs.indices) {
                    assertEquals(rawFaces[i].uvs[j], cachedDefault.faces[i].uvs[j], 1e-5f)
                }
            }
        } finally {
            hudPass.destroy()
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun uploadHudFacesMirrorsNegativeScalePlanarPrimBeforeProjectingMatchingFilament() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        val session = ViewerSession(stubHttp, scope)
        val meshes = MeshFetcher(stubHttp, scope, { null })
        val sculpts = SculptFetcher(stubHttp, scope, { null })
        val materials = MaterialFetcher(stubHttp, scope, { null })
        val texFetcher = TextureFetcher(stubHttp, scope, { null })
        val textures = GlesTextureCache(
            fetcher = texFetcher,
            isEs3 = true,
            sharedPool = pool,
            uploadOverride = { _, data ->
                GlesTexture(glId = 101, hasAlpha = data.hasAlpha, width = data.width, height = data.height)
            },
            deleteOverride = { _ -> },
            clockNs = { 1_000_000L },
        )
        val uploadedFaces = ArrayList<MeshFace>()
        val hudPass = GlesHudPass(
            session = session,
            meshes = meshes,
            sculpts = sculpts,
            textures = textures,
            isEs3 = true,
            sharedPool = pool,
            materialFetcher = materials,
            drawOps = RecordingHudDrawOps(),
            uniformUploader = RecordingUniformUploader(),
            drawMeshOverride = { _, _ -> },
            uploadStaticFace = { face, _, _ ->
                uploadedFaces += face
                GlesMeshBuffer(
                    vbo = 0,
                    ibo = 0,
                    indexCount = face.indices.size,
                    indexType = 0,
                    vertexCount = face.vertexCount,
                    faceIndex = face.faceIndex,
                    isRigged = false,
                    boundsCenter = Vec3.ZERO,
                    boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
                )
            },
        )
        try {
            hudPass.setViewport(1080, 1920)
            val program = createResolvedHudProgram()
            val texId = UUID.randomUUID()
            pool.putTexture(texId, sampleRgbaTexture())
            val _ = textures.get(texId, highPriority = true)

            val mirroredScale = Vec3(-0.05f, 0.8f, 0.2f)
            val mask = Geometry.mirrorMask(mirroredScale.x, mirroredScale.y, mirroredScale.z)
            assertEquals(1, mask)

            val planarFaceApp = FaceAppearance(
                textureId = texId,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
                texGen = FaceAppearance.TEX_GEN_PLANAR,
            )
            val mirroredPlanarObj = SimObject(
                localId = 710L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = mirroredScale,
                params = PrimParams(),
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                textures = TextureEntry(default = planarFaceApp, faces = emptyMap()),
            )
            session.scene.putForTest(mirroredPlanarObj)

            val _ = hudPass.syncAndDraw(
                program = program,
                visibleHudIds = listOf(710L),
                transformFor = { HudLayoutTransform() },
                structuralVersion = session.scene.structuralVersion,
                hudStateRevision = 1L,
            )

            // Filament / 3D GLES order: mirror raw prim faces first, then apply PlanarUvProjector.
            val rawFaces = PrimVolume.build(mirroredPlanarObj.params).faces
            val expectedFilamentFaces = PlanarUvProjector.applyIfNeeded(
                rawFaces.map { Geometry.mirrorFace(it, mask) },
                mirroredPlanarObj.scale,
                mirroredPlanarObj.textures,
            )
            // Wrong order: project before mirroring.
            val wrongOrderFaces = PlanarUvProjector.applyIfNeeded(
                rawFaces,
                mirroredPlanarObj.scale,
                mirroredPlanarObj.textures,
            ).map { Geometry.mirrorFace(it, mask) }

            assertEquals(expectedFilamentFaces.size, uploadedFaces.size)
            var anyDiffFromWrongOrder = false
            for (i in expectedFilamentFaces.indices) {
                val expected = expectedFilamentFaces[i]
                val actual = uploadedFaces[i]
                val wrong = wrongOrderFaces[i]
                assertEquals(expected.faceIndex, actual.faceIndex)
                assertEquals(expected.positions.size, actual.positions.size)
                for (j in expected.positions.indices) {
                    assertEquals(expected.positions[j], actual.positions[j], 1e-5f)
                    assertEquals(expected.normals[j], actual.normals[j], 1e-5f)
                }
                assertEquals(expected.indices.size, actual.indices.size)
                for (j in expected.indices.indices) {
                    assertEquals(expected.indices[j], actual.indices[j])
                }
                assertEquals(expected.uvs.size, actual.uvs.size)
                for (j in expected.uvs.indices) {
                    assertEquals(expected.uvs[j], actual.uvs[j], 1e-5f)
                    if (kotlin.math.abs(expected.uvs[j] - wrong.uvs[j]) > 1e-3f) {
                        anyDiffFromWrongOrder = true
                    }
                }
            }
            assertTrue(
                "Mirrored planar prim UVs must differ from project-before-mirror order",
                anyDiffFromWrongOrder,
            )
        } finally {
            hudPass.destroy()
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun uploadHudFacesKeysCachesAndMirrorsPlanarHudMeshesAndSculpts() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        val session = ViewerSession(stubHttp, scope)
        val meshes = MeshFetcher(stubHttp, scope, { null })
        val sculpts = SculptFetcher(stubHttp, scope, { null })
        val materials = MaterialFetcher(stubHttp, scope, { null })
        val texFetcher = TextureFetcher(stubHttp, scope, { null })
        val textures = GlesTextureCache(
            fetcher = texFetcher,
            isEs3 = true,
            sharedPool = pool,
            uploadOverride = { _, data ->
                GlesTexture(glId = 102, hasAlpha = data.hasAlpha, width = data.width, height = data.height)
            },
            deleteOverride = { _ -> },
            clockNs = { 1_000_000L },
        )

        val meshAssetId = UUID.randomUUID()
        val sculptAssetId = UUID.randomUUID()
        val rawMeshFace = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(
                0.5f, -0.5f, -0.5f,
                0.5f, 0.5f, -0.5f,
                0.5f, 0.5f, 0.5f,
                0.5f, -0.5f, 0.5f,
            ),
            normals = floatArrayOf(
                1f, 0f, 0f,
                1f, 0f, 0f,
                1f, 0f, 0f,
                1f, 0f, 0f,
            ),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f),
            indices = intArrayOf(0, 1, 2, 0, 2, 3),
        )
        val sculptImg = J2kImage(
            width = 16,
            height = 16,
            components = 3,
            data = ByteArray(16 * 16 * 3) { i -> ((i * 31) and 0xFF).toByte() },
        )
        val coordinator = SharedHudPassCoordinator(
            scene = session.scene,
            knownName = { null },
            touchObject = { _, _, _, _, _, _, _ -> },
            requestMesh = {},
            peekMesh = { id, lod ->
                if (id == meshAssetId) LlMesh.Decoded(lod = lod, faces = listOf(rawMeshFace), hasSkin = false, skin = null) else null
            },
            hasMeshFailure = { false },
            requestSculpt = { it == sculptAssetId },
            peekSculpt = { if (it == sculptAssetId) sculptImg else null },
            hasSculptFailure = { false },
            lodFactorProvider = { 2f },
            geometrySignature = { it.localId.toInt() },
        )
        val uploadedStatic = ArrayList<MeshFace>()
        val hudPass = GlesHudPass(
            session = session,
            meshes = meshes,
            sculpts = sculpts,
            textures = textures,
            isEs3 = true,
            sharedPool = pool,
            materialFetcher = materials,
            drawOps = RecordingHudDrawOps(),
            uniformUploader = RecordingUniformUploader(),
            drawMeshOverride = { _, _ -> },
            uploadPackedFace = { packed, _, _ ->
                GlesMeshBuffer(
                    vbo = 0,
                    ibo = 0,
                    indexCount = packed.indexCount,
                    indexType = 0,
                    vertexCount = packed.vertexCount,
                    faceIndex = packed.faceIndex,
                    isRigged = false,
                    boundsCenter = packed.boundsCenter,
                    boundsHalfExtents = packed.boundsHalfExtents,
                )
            },
            uploadStaticFace = { face, _, _ ->
                uploadedStatic += face
                GlesMeshBuffer(
                    vbo = 0,
                    ibo = 0,
                    indexCount = face.indices.size,
                    indexType = 0,
                    vertexCount = face.vertexCount,
                    faceIndex = face.faceIndex,
                    isRigged = false,
                    boundsCenter = Vec3.ZERO,
                    boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
                )
            },
            passCoordinatorOverride = coordinator,
        )
        try {
            hudPass.setViewport(1080, 1920)
            val program = createResolvedHudProgram()
            val texId = UUID.randomUUID()
            pool.putTexture(texId, sampleRgbaTexture())
            val _ = textures.get(texId, highPriority = true)

            val planarApp = FaceAppearance(
                textureId = texId,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
                texGen = FaceAppearance.TEX_GEN_PLANAR,
            )
            val defaultApp = planarApp.copy(texGen = FaceAppearance.TEX_GEN_DEFAULT)
            val planarTe = TextureEntry(default = planarApp, faces = emptyMap())
            val defaultTe = TextureEntry(default = defaultApp, faces = emptyMap())

            val posScale = Vec3(0.05f, 0.8f, 0.25f)
            val negScale = Vec3(-0.4f, 0.8f, 0.25f)
            val negMask = Geometry.mirrorMask(negScale.x, negScale.y, negScale.z)
            assertTrue("Expected non-zero mirrorMask for negative scale", negMask != 0)

            val planarMeshObj = SimObject(
                localId = 801L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = posScale,
                sculpt = SculptInfo(assetId = meshAssetId, type = 5),
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                textures = planarTe,
            )
            val defaultMeshObj = planarMeshObj.copy(
                localId = 802L,
                fullId = UUID.randomUUID(),
                textures = defaultTe,
            )
            val mirroredPlanarMeshObj = planarMeshObj.copy(
                localId = 803L,
                fullId = UUID.randomUUID(),
                scale = negScale,
            )
            val planarSculptObj = SimObject(
                localId = 804L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = posScale,
                sculpt = SculptInfo(assetId = sculptAssetId, type = 1),
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                textures = planarTe,
            )
            val defaultSculptObj = planarSculptObj.copy(
                localId = 805L,
                fullId = UUID.randomUUID(),
                textures = defaultTe,
            )
            val mirroredPlanarSculptObj = planarSculptObj.copy(
                localId = 806L,
                fullId = UUID.randomUUID(),
                scale = negScale,
            )
            for (obj in listOf(
                planarMeshObj,
                defaultMeshObj,
                mirroredPlanarMeshObj,
                planarSculptObj,
                defaultSculptObj,
                mirroredPlanarSculptObj,
            )) {
                session.scene.putForTest(obj)
            }

            // 1. Pinned pool caches planar HUD mesh and sculpt under non-null planarKey (never planarKey = null).
            pool.beginBackendSwapPin()
            val meshLod = coordinator.selectMeshLodName(planarMeshObj)
            val meshPlanarKey = PlanarUvProjector.cacheKey(planarMeshObj.textures, planarMeshObj.scale)
            assertNotNull(meshPlanarKey)
            val sharedPlanarMeshKey = SharedGeometryKey.Mesh(meshAssetId, meshLod, mirrorMask = 0, planarKey = meshPlanarKey)
            val sharedDefaultMeshKey = SharedGeometryKey.Mesh(meshAssetId, meshLod, mirrorMask = 0, planarKey = null)
            val sharedPlanarSculptKey = SharedGeometryKey.Sculpt(sculptAssetId, type = 1, mirrorMask = 0, planarKey = meshPlanarKey)
            val sharedDefaultSculptKey = SharedGeometryKey.Sculpt(sculptAssetId, type = 1, mirrorMask = 0, planarKey = null)

            val _ = hudPass.syncAndDraw(
                program = program,
                visibleHudIds = listOf(801L, 804L),
                transformFor = { HudLayoutTransform() },
                structuralVersion = session.scene.structuralVersion,
                hudStateRevision = 1L,
            )
            val cachedPlanarMesh = pool.getGeometry(sharedPlanarMeshKey)
            assertNotNull("Planar HUD mesh must cache under SharedGeometryKey.Mesh with planarKey", cachedPlanarMesh)
            assertNull("Planar HUD mesh must not populate planarKey=null entry", pool.getGeometry(sharedDefaultMeshKey))
            val expectedPlanarMesh = PlanarUvProjector.applyIfNeeded(listOf(rawMeshFace), posScale, planarTe).single()
            for (i in expectedPlanarMesh.uvs.indices) {
                assertEquals(expectedPlanarMesh.uvs[i], cachedPlanarMesh!!.faces.single().uvs[i], 1e-5f)
            }

            val cachedPlanarSculpt = pool.getGeometry(sharedPlanarSculptKey)
            assertNotNull("Planar HUD sculpt must cache under SharedGeometryKey.Sculpt with planarKey", cachedPlanarSculpt)
            assertNull("Planar HUD sculpt must not populate planarKey=null entry", pool.getGeometry(sharedDefaultSculptKey))
            val rawSculpt = Sculpt.build(sculptImg, 1)
            val expectedPlanarSculpt = PlanarUvProjector.applyIfNeeded(listOf(rawSculpt), posScale, planarTe).single()
            for (i in expectedPlanarSculpt.uvs.indices) {
                assertEquals(expectedPlanarSculpt.uvs[i], cachedPlanarSculpt!!.faces.single().uvs[i], 1e-5f)
            }

            // 2. Non-planar HUD mesh and sculpt cache under planarKey = null with original UVs.
            val _ = hudPass.syncAndDraw(
                program = program,
                visibleHudIds = listOf(802L, 805L),
                transformFor = { HudLayoutTransform() },
                structuralVersion = session.scene.structuralVersion,
                hudStateRevision = 2L,
            )
            val cachedDefaultMesh = pool.getGeometry(sharedDefaultMeshKey)
            assertNotNull("Non-planar HUD mesh must cache under planarKey=null", cachedDefaultMesh)
            for (i in rawMeshFace.uvs.indices) {
                assertEquals(rawMeshFace.uvs[i], cachedDefaultMesh!!.faces.single().uvs[i], 1e-5f)
            }
            val cachedDefaultSculpt = pool.getGeometry(sharedDefaultSculptKey)
            assertNotNull("Non-planar HUD sculpt must cache under planarKey=null", cachedDefaultSculpt)
            for (i in rawSculpt.uvs.indices) {
                assertEquals(rawSculpt.uvs[i], cachedDefaultSculpt!!.faces.single().uvs[i], 1e-5f)
            }

            // 3. Mirrored negative-scale planar HUD mesh and sculpt mirror before planar UV projection.
            pool.endBackendSwapPin()
            uploadedStatic.clear()
            val _ = hudPass.syncAndDraw(
                program = program,
                visibleHudIds = listOf(803L),
                transformFor = { HudLayoutTransform() },
                structuralVersion = session.scene.structuralVersion,
                hudStateRevision = 3L,
            )
            val expectedMirroredMesh = PlanarUvProjector.applyIfNeeded(
                listOf(Geometry.mirrorFace(rawMeshFace, negMask)),
                negScale,
                planarTe,
            ).single()
            val wrongOrderMesh = Geometry.mirrorFace(
                PlanarUvProjector.applyIfNeeded(listOf(rawMeshFace), negScale, planarTe).single(),
                negMask,
            )
            assertEquals(1, uploadedStatic.size)
            for (i in expectedMirroredMesh.uvs.indices) {
                assertEquals(expectedMirroredMesh.uvs[i], uploadedStatic.single().uvs[i], 1e-5f)
            }
            assertTrue(
                "Mirrored planar HUD mesh UVs must differ from project-before-mirror order",
                kotlin.math.abs(expectedMirroredMesh.uvs[0] - wrongOrderMesh.uvs[0]) > 1e-3f,
            )

            uploadedStatic.clear()
            val _ = hudPass.syncAndDraw(
                program = program,
                visibleHudIds = listOf(806L),
                transformFor = { HudLayoutTransform() },
                structuralVersion = session.scene.structuralVersion,
                hudStateRevision = 4L,
            )
            val expectedMirroredSculpt = PlanarUvProjector.applyIfNeeded(
                listOf(Geometry.mirrorFace(rawSculpt, negMask)),
                negScale,
                planarTe,
            ).single()
            val wrongOrderSculpt = Geometry.mirrorFace(
                PlanarUvProjector.applyIfNeeded(listOf(rawSculpt), negScale, planarTe).single(),
                negMask,
            )
            assertEquals(1, uploadedStatic.size)
            var anySculptDiff = false
            for (i in expectedMirroredSculpt.uvs.indices) {
                assertEquals(expectedMirroredSculpt.uvs[i], uploadedStatic.single().uvs[i], 1e-5f)
                if (kotlin.math.abs(expectedMirroredSculpt.uvs[i] - wrongOrderSculpt.uvs[i]) > 1e-3f) {
                    anySculptDiff = true
                }
            }
            assertTrue(
                "Mirrored planar HUD sculpt UVs must differ from project-before-mirror order",
                anySculptDiff,
            )
        } finally {
            hudPass.destroy()
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun plannerPreloadsEmissiveTexturePopulatesEmissiveAndGlowAndSkipsInvisibleSentinels() {
        val baseTexId = UUID.randomUUID()
        val emissiveTexId = UUID.randomUUID()
        val emissiveKhr = TextureTransform(offsetU = 0.25f, offsetV = 0.5f, scaleU = 0.5f, scaleV = 0.5f, rotation = 0.5f)
        val pbrWithEmissive = ResolvedPbr.resolve(null, null).copy(
            emissive = floatArrayOf(0.8f, 0.4f, 0.2f),
            textures = mapOf(TextureSlot.EMISSIVE to emissiveTexId),
            transforms = mapOf(TextureSlot.EMISSIVE to emissiveKhr),
        )
        val pbrWithInvisibleEmissive = ResolvedPbr.resolve(null, null).copy(
            emissive = floatArrayOf(0.5f, 0.5f, 0.5f),
            textures = mapOf(TextureSlot.EMISSIVE to AvatarTextureSlots.IMG_INVISIBLE),
            transforms = mapOf(TextureSlot.EMISSIVE to emissiveKhr),
        )

        assertEquals(emissiveTexId, GlesHudDrawPlanner.preloadEmissiveTextureId(pbrWithEmissive))
        assertNull(GlesHudDrawPlanner.preloadEmissiveTextureId(pbrWithInvisibleEmissive))
        assertNull(GlesHudDrawPlanner.preloadEmissiveTextureId(null))

        val resolvedIds = ArrayList<UUID>()
        val whiteTextureId = 999
        val glowingApp = FaceAppearance(
            textureId = baseTexId,
            color = floatArrayOf(0.2f, 0.2f, 0.2f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0.35f,
        )
        val plan = GlesHudDrawPlanner.plan(
            candidates = listOf(
                GlesHudFaceCandidate(0, 0f, identityMatrix, "pbr-emissive-button", glowingApp, pbr = pbrWithEmissive),
                GlesHudFaceCandidate(0, 0.01f, identityMatrix, "invisible-emissive-sentinel", glowingApp, pbr = pbrWithInvisibleEmissive),
            ),
            whiteTextureId = whiteTextureId,
            resolveTexture = { id ->
                resolvedIds += id
                when (id) {
                    baseTexId -> GlesTexture(glId = 10, hasAlpha = false, width = 64, height = 64, isTopDown = false)
                    emissiveTexId -> GlesTexture(glId = 20, hasAlpha = false, width = 64, height = 64, isTopDown = true)
                    else -> null
                }
            },
        )

        // Invisible emissive sentinel must never be resolved.
        assertFalse(AvatarTextureSlots.IMG_INVISIBLE in resolvedIds)
        assertTrue(emissiveTexId in resolvedIds)
        assertEquals(2, plan.opaque.size)

        val emissiveCmd = plan.opaque[0]
        assertEquals(20, emissiveCmd.emissiveGlTextureId)
        assertTrue(emissiveCmd.emissiveFlipY)
        assertEquals(0.8f, emissiveCmd.emissiveR, 1e-6f)
        assertEquals(0.4f, emissiveCmd.emissiveG, 1e-6f)
        assertEquals(0.2f, emissiveCmd.emissiveB, 1e-6f)
        assertEquals(emissiveKhr, emissiveCmd.khrEmissive)
        assertEquals(cos(0.5f), emissiveCmd.khrEmissiveCos, 1e-6f)
        assertEquals(sin(0.5f), emissiveCmd.khrEmissiveSin, 1e-6f)
        assertEquals(0.35f, emissiveCmd.glow, 1e-6f)

        val sentinelCmd = plan.opaque[1]
        assertEquals(whiteTextureId, sentinelCmd.emissiveGlTextureId)
        assertFalse(sentinelCmd.emissiveFlipY)
        assertNull(sentinelCmd.khrEmissive)
        assertEquals(0.5f, sentinelCmd.emissiveR, 1e-6f)
        assertEquals(0.35f, sentinelCmd.glow, 1e-6f)
    }

    @Test
    fun stateTrackerDeduplicatesEmissiveAndGlowUniformUploads() {
        val program = GlesProgram(
            id = GlesShaderProgramId.HUD,
            handle = 1,
            glslVersionLabel = "300 es",
            maxBones = 0,
        )
        val locations = mapOf(
            "uOrthoProj" to 1,
            "uTex" to 2,
            "uModel" to 3,
            "uTexFlipY" to 4,
            "uColor" to 5,
            "uUvTransform" to 6,
            "uUvRot" to 7,
            "uAlphaCutoff" to 8,
            "uKhrBaseXform" to 9,
            "uKhrBaseRot" to 10,
            "uPbrMapFlipY" to 12,
            "uEmissiveFactor" to 13,
            "uKhrEmissiveXform" to 14,
            "uKhrEmissiveRot" to 15,
            "uGlow" to 16,
        )
        program.resolveDrawLocations(
            uniformLookup = { name -> locations[name] ?: -1 },
            attribLookup = { -1 },
        )
        assertEquals(12, program.uPbrMapFlipYLoc)
        assertEquals(13, program.uEmissiveFactorLoc)
        assertEquals(14, program.uKhrEmissiveXformLoc)
        assertEquals(15, program.uKhrEmissiveRotLoc)
        assertEquals(16, program.uGlowLoc)

        val tracker = GlesHudDrawStateTracker()
        val uploader = RecordingUniformUploader()
        val cmd1 = GlesHudDrawCommand(
            orderIndex = 0,
            viewZ = 0f,
            modelMatrix = identityMatrix,
            mesh = "glow-button-0",
            glTextureId = 42,
            r = 1f,
            g = 1f,
            b = 1f,
            a = 1f,
            repeatU = 1f,
            repeatV = 1f,
            offsetU = 0f,
            offsetV = 0f,
            rotation = 0f,
            alphaCutoff = 0f,
            emissiveGlTextureId = 77,
            emissiveFlipY = true,
            emissiveR = 0.9f,
            emissiveG = 0.2f,
            emissiveB = 0.1f,
            khrEmissive = TextureTransform(offsetU = 0.1f, offsetV = 0.2f, scaleU = 0.5f, scaleV = 0.5f, rotation = 0.3f),
            glow = 0.25f,
        )

        tracker.reset()
        tracker.applyCommand(program, cmd1, uploader)
        assertEquals(1, uploader.bindEmissiveTextureCalls)
        assertEquals(77, uploader.lastEmissiveGlTextureId)
        assertEquals(1, uploader.emissiveFlipYCalls)
        assertEquals(1, uploader.emissiveFactorCalls)
        assertEquals(1, uploader.khrEmissiveXformCalls)
        assertEquals(1, uploader.khrEmissiveRotCalls)
        assertEquals(1, uploader.glowCalls)
        assertEquals(12, uploader.lastEmissiveFlipYLoc)
        assertEquals(13, uploader.lastEmissiveFactorLoc)
        assertEquals(14, uploader.lastKhrEmissiveXformLoc)
        assertEquals(15, uploader.lastKhrEmissiveRotLoc)
        assertEquals(16, uploader.lastGlowLoc)

        // Identical command uploads nothing.
        uploader.resetCounts()
        tracker.applyCommand(program, cmd1.copy(mesh = "glow-button-1"), uploader)
        assertEquals(0, uploader.bindEmissiveTextureCalls)
        assertEquals(0, uploader.totalUniformCalls)

        // Changing only emissive texture, emissive factor, and glow uploads only those deltas.
        uploader.resetCounts()
        tracker.applyCommand(
            program,
            cmd1.copy(mesh = "glow-button-2", emissiveGlTextureId = 88, emissiveG = 0.7f, glow = 0.6f),
            uploader,
        )
        assertEquals(1, uploader.bindEmissiveTextureCalls)
        assertEquals(88, uploader.lastEmissiveGlTextureId)
        assertEquals(1, uploader.emissiveFactorCalls)
        assertEquals(1, uploader.glowCalls)
        assertEquals(0, uploader.emissiveFlipYCalls)
        assertEquals(0, uploader.khrEmissiveXformCalls)
        assertEquals(0, uploader.khrEmissiveRotCalls)
        assertEquals(2, uploader.totalUniformCalls)
    }

    @Test
    fun hudShaderDeclaresEmissiveAndGlowUniformsInBothEs3AndEs2() {
        val required = GlesShaderCatalogTestFixtures.requiredUniforms(GlesShaderProgramId.HUD)
        for (uniform in listOf("uEmissiveMap", "uPbrMapFlipY", "uEmissiveFactor", "uKhrEmissiveXform", "uKhrEmissiveRot", "uGlow")) {
            assertTrue("HUD requiredUniforms must include $uniform", uniform in required)
        }
        for (useEs3 in listOf(true, false)) {
            val label = if (useEs3) "ES3" else "ES2"
            val pair = GlesShaderCatalog.shaderPair(GlesShaderProgramId.HUD, useEs3 = useEs3)
            val fs = pair.fragmentSource
            assertTrue("$label HUD shader must declare uEmissiveMap", "uniform sampler2D uEmissiveMap;" in fs)
            assertTrue("$label HUD shader must declare uPbrMapFlipY", "uniform vec4 uPbrMapFlipY;" in fs)
            assertTrue("$label HUD shader must declare uEmissiveFactor", "uniform vec3 uEmissiveFactor;" in fs)
            assertTrue("$label HUD shader must declare uKhrEmissiveXform", "uniform vec4 uKhrEmissiveXform;" in fs)
            assertTrue("$label HUD shader must declare uKhrEmissiveRot", "uniform vec2 uKhrEmissiveRot;" in fs)
            assertTrue("$label HUD shader must declare uGlow", "uniform float uGlow;" in fs)
            assertTrue("$label HUD shader must add linear glow and emissive before linearToSrgb", "baseLinear + baseLinear * uGlow + emissiveLinear" in fs)
            assertTrue("$label HUD shader must convert back via linearToSrgb", "linearToSrgb(finalLinear)" in fs)
        }
    }

    @Test
    fun collectActiveTexturesIncludesPbrEmissiveAndFiltersNullInvisibleAndBomSentinels() {
        val harness = createHudPassHarness(facesPerPrim = 5)
        try {
            val baseTexId = UUID.randomUUID()
            val pbrBaseTexId = UUID.randomUUID()
            val pbrEmissiveTexId = UUID.randomUUID()
            val fallbackBaseTexId = UUID.randomUUID()

            putHudPrim(harness, 801L, baseTexId, AttachmentPoint.HUD_TOP_LEFT)
            putHudPrim(harness, 802L, fallbackBaseTexId, AttachmentPoint.HUD_BOTTOM_RIGHT)
            harness.session.scene.applyOverride(
                OverridePayload(
                    localId = 801,
                    faces = listOf(
                        // Face 0: valid PBR base color + valid PBR emissive texture.
                        0 to MaterialOverride(
                            textures = listOf(pbrBaseTexId, null, null, pbrEmissiveTexId),
                        ),
                        // Face 1: null UUID in emissive slot -> ignored.
                        1 to MaterialOverride(
                            textures = listOf(null, null, null, FaceAppearance.NULL_ID),
                        ),
                        // Face 2: IMG_INVISIBLE sentinel in emissive slot -> ignored.
                        2 to MaterialOverride(
                            textures = listOf(null, null, null, AvatarTextureSlots.IMG_INVISIBLE),
                        ),
                        // Face 3: IMG_TRANSPARENT sentinel in emissive slot -> ignored.
                        3 to MaterialOverride(
                            textures = listOf(null, null, null, AvatarTextureSlots.IMG_TRANSPARENT),
                        ),
                        // Face 4: unowned BoM sentinel in emissive slot -> ignored.
                        4 to MaterialOverride(
                            textures = listOf(null, null, null, AvatarTextureSlots.BOM_UPPER),
                        ),
                    ),
                ),
            )

            val _ = harness.hudPass.syncAndDraw(
                program = null,
                visibleHudIds = listOf(801L, 802L),
                transformFor = { HudLayoutTransform() },
                structuralVersion = harness.session.scene.structuralVersion,
                hudStateRevision = 1L,
            )

            val active = HashSet<UUID>()
            harness.hudPass.collectActiveTextures(active)
            assertEquals(
                "collectActiveTextures must include both base and PBR emissive textures and omit invalid/sentinel emissive UUIDs",
                setOf(baseTexId, pbrBaseTexId, pbrEmissiveTexId, fallbackBaseTexId),
                active,
            )

            // Verify every BoM channel sentinel is ignored when placed in the emissive slot.
            for (channel in AvatarTextureSlots.BOM_CHANNELS) {
                harness.session.scene.applyOverride(
                    OverridePayload(
                        localId = 802,
                        faces = listOf(
                            0 to MaterialOverride(
                                textures = listOf(null, null, null, channel.sentinelUuid),
                            ),
                        ),
                    ),
                )
                active.clear()
                harness.hudPass.collectActiveTextures(active)
                assertFalse(
                    "Unowned BoM sentinel ${channel.label} in emissive slot must not enter active set",
                    channel.sentinelUuid in active,
                )
            }

            // When PBR materials are disabled, PBR base and emissive textures are omitted and legacy diffuse remains.
            harness.hudPass.pbrMaterialsEnabled = false
            active.clear()
            harness.hudPass.collectActiveTextures(active)
            assertEquals(
                "Disabling PBR materials must omit PBR base and emissive textures from collectActiveTextures",
                setOf(baseTexId, fallbackBaseTexId),
                active,
            )
        } finally {
            harness.close()
        }
    }

    @Test
    fun collectActiveTexturesProtectsHudPbrEmissiveTextureFromCacheEviction() {
        val harness = createHudPassHarness(facesPerPrim = 1)
        try {
            val data = sampleRgbaTexture(size = 32)
            val singleTexBytes = TextureEviction.gpuBytes(data)

            val baseTexId = UUID.randomUUID()
            val emissiveTexId = UUID.randomUUID()
            val staleTexId = UUID.randomUUID()
            val incomingTexId = UUID.randomUUID()

            harness.pool.putTexture(baseTexId, data)
            harness.pool.putTexture(emissiveTexId, data)
            harness.pool.putTexture(staleTexId, data)
            harness.pool.putTexture(incomingTexId, data)

            putHudPrim(harness, 803L, baseTexId, AttachmentPoint.HUD_TOP_LEFT)
            harness.session.scene.applyOverride(
                OverridePayload(
                    localId = 803,
                    faces = listOf(
                        0 to MaterialOverride(
                            textures = listOf(null, null, null, emissiveTexId),
                        ),
                    ),
                ),
            )

            val _ = harness.hudPass.syncAndDraw(
                program = null,
                visibleHudIds = listOf(803L),
                transformFor = { HudLayoutTransform() },
                structuralVersion = harness.session.scene.structuralVersion,
                hudStateRevision = 1L,
            )

            // Budget holds 3 textures: base + emissive (both active) + 1 evictable slot.
            harness.textures.budgetBytes = singleTexBytes * 3L
            harness.textures.collectActiveTextureIds = {
                HashSet<UUID>().also { harness.hudPass.collectActiveTextures(it) }
            }

            // Upload emissiveTexId oldest, then baseTexId, then staleTexId so emissiveTexId would be
            // the LRU victim if collectActiveTextures did not protect it.
            harness.textures.beginFrame()
            assertNotNull(harness.textures.get(emissiveTexId, highPriority = true))
            harness.textures.beginFrame()
            assertNotNull(harness.textures.get(baseTexId, highPriority = true))
            harness.textures.beginFrame()
            assertNotNull(harness.textures.get(staleTexId, highPriority = true))

            // Advance past the recent-frame protection window and upload a 4th texture.
            repeat(4) { harness.textures.beginFrame() }
            assertNotNull(harness.textures.get(incomingTexId, highPriority = true))

            assertNotNull(
                "Active HUD PBR emissive texture must survive LRU cache eviction",
                harness.textures.peekResident(emissiveTexId),
            )
            assertNotNull(
                "Active HUD base texture must survive LRU cache eviction",
                harness.textures.peekResident(baseTexId),
            )
            assertNull(
                "Unreferenced stale texture must be evicted instead of active HUD emissive texture",
                harness.textures.peekResident(staleTexId),
            )
        } finally {
            harness.close()
        }
    }

    @Test
    fun spinningHudMemberUpdatesModelMatrixPerFrameOnCachedPlanWithoutRebuildingSlotGeometry() {
        val harness = createHudPassHarness(facesPerPrim = 1)
        try {
            val baseNs = 1_000_000_000L
            val texId = UUID.randomUUID()
            harness.pool.putTexture(texId, sampleRgbaTexture(size = 16))
            val hudRoot = SimObject(
                localId = 850L,
                fullId = UUID.randomUUID(),
                parentId = 1L,
                pcode = PCode.PRIM,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = Vec3(0.05f, 0.25f, 0.25f),
                angularVelocity = Vec3((kotlin.math.PI / 2.0).toFloat(), 0f, 0f),
                motionTimestampNanos = baseNs,
                textures = TextureEntry(default = faceApp(texId), faces = emptyMap()),
            )
            harness.session.scene.putForTest(hudRoot)
            harness.hudPass.setViewport(1000, 1000)

            // Frame 0: builds slot and draw plan once.
            val _ = harness.hudPass.syncAndDraw(
                program = harness.program,
                visibleHudIds = listOf(850L),
                transformFor = { HudLayoutTransform() },
                elapsedSeconds = 0f,
                nowNanos = baseNs,
                structuralVersion = harness.session.scene.structuralVersion,
                hudStateRevision = 1L,
            )
            val matrixAtT0 = harness.uploader.lastModelMatrix!!.copyOf()
            assertEquals(1, harness.hudPass.slotRebuildCount)
            assertEquals(1, harness.hudPass.planBuildCount)
            assertEquals(0, harness.hudPass.planReuseCount)
            assertEquals(1, harness.hudPass.angularStepCount)

            // Frame 1 at +1.0s (past 0.5s dead-reckoning cap): reuses cached plan & slot geometry,
            // steps spinning member matrix in place.
            val _ = harness.hudPass.syncAndDraw(
                program = harness.program,
                visibleHudIds = listOf(850L),
                transformFor = { HudLayoutTransform() },
                elapsedSeconds = 1f,
                nowNanos = baseNs + 1_000_000_000L,
                structuralVersion = harness.session.scene.structuralVersion,
                hudStateRevision = 1L,
            )
            val matrixAtT1 = harness.uploader.lastModelMatrix!!.copyOf()
            assertEquals("Spinning HUD must not rebuild slot geometry each frame", 1, harness.hudPass.slotRebuildCount)
            assertEquals("Spinning HUD must reuse cached draw plan", 1, harness.hudPass.planBuildCount)
            assertEquals(1, harness.hudPass.planReuseCount)
            assertEquals(2, harness.hudPass.angularStepCount)

            // Verify model matrix rotated by 90 degrees (rotation elements differ significantly).
            var maxRotDiff = 0f
            for (i in 0 until 12) {
                val diff = kotlin.math.abs(matrixAtT1[i] - matrixAtT0[i])
                if (diff > maxRotDiff) maxRotDiff = diff
            }
            assertTrue("Expected rotated modelMatrix after 1.0s spin, maxRotDiff=$maxRotDiff", maxRotDiff > 0.2f)
        } finally {
            harness.close()
        }
    }

    @Test
    fun hudShaderSeparatesOutputAlphaFromAlphaCutoffInBothEs3AndEs2() {
        val required = GlesShaderCatalogTestFixtures.requiredUniforms(GlesShaderProgramId.HUD)
        assertTrue("HUD requiredUniforms must include uBlendAlpha", "uBlendAlpha" in required)
        for (useEs3 in listOf(true, false)) {
            val label = if (useEs3) "ES3" else "ES2"
            val pair = GlesShaderCatalog.shaderPair(GlesShaderProgramId.HUD, useEs3 = useEs3)
            val fs = pair.fragmentSource
            assertTrue("$label HUD shader must declare uBlendAlpha", "uniform float uBlendAlpha;" in fs)
            assertTrue(
                "$label HUD shader must keep alpha cutoff discard",
                "if (uAlphaCutoff > 0.0 && alpha < uAlphaCutoff) discard;" in fs,
            )
            assertTrue(
                "$label HUD shader must output 1.0 alpha unless uBlendAlpha > 0.5",
                "uBlendAlpha > 0.5 ? alpha : 1.0" in fs,
            )
            assertFalse(
                "$label HUD shader must not tie output alpha to uAlphaCutoff",
                "uAlphaCutoff > 0.0 ? alpha : 1.0" in fs,
            )
        }
    }

    @Test
    fun hudDrawPlannerAndStateTrackerUploadOpaqueAlphaForMaskedAndBlendedAlphaForBlended() {
        val texId = UUID.randomUUID()
        val alphaTex = GlesTexture(glId = 55, hasAlpha = true, width = 64, height = 64)
        val opaquePbr = pbrMaterial(alphaMode = AlphaMode.OPAQUE)
        val maskPbr = pbrMaterial(alphaMode = AlphaMode.MASK, alphaCutoff = 0.5f)
        val maskZeroCutoffPbr = pbrMaterial(alphaMode = AlphaMode.MASK, alphaCutoff = 0f)
        val blendPbr = pbrMaterial(baseColor = floatArrayOf(1f, 1f, 1f, 0.7f), alphaMode = AlphaMode.BLEND)

        val plan = GlesHudDrawPlanner.plan(
            candidates = listOf(
                GlesHudFaceCandidate(0, -0.03f, identityMatrix, "opaque-face", faceApp(texId), pbr = opaquePbr),
                GlesHudFaceCandidate(0, -0.02f, identityMatrix, "mask-face", faceApp(texId), pbr = maskPbr),
                GlesHudFaceCandidate(0, -0.01f, identityMatrix, "mask-zero-cutoff", faceApp(texId), pbr = maskZeroCutoffPbr),
                GlesHudFaceCandidate(0, 0.0f, identityMatrix, "blend-face", faceApp(texId), pbr = blendPbr),
            ),
            whiteTextureId = 1,
            resolveTexture = { id -> if (id == texId) alphaTex else null },
        )

        val opaqueCmd = plan.opaque.first { it.mesh == "opaque-face" }
        val maskCmd = plan.opaque.first { it.mesh == "mask-face" }
        val maskZeroCmd = plan.opaque.first { it.mesh == "mask-zero-cutoff" }
        val blendCmd = plan.blended.first { it.mesh == "blend-face" }
        assertFalse("OPAQUE face must not enable blended output alpha", opaqueCmd.blendAlpha)
        assertEquals(0f, opaqueCmd.alphaCutoff, 1e-6f)
        assertFalse("MASK face must not enable blended output alpha", maskCmd.blendAlpha)
        assertEquals(0.5f, maskCmd.alphaCutoff, 1e-6f)
        assertFalse("MASK face with alphaCutoff == 0f must still output opaque 1.0 alpha", maskZeroCmd.blendAlpha)
        assertEquals(0f, maskZeroCmd.alphaCutoff, 1e-6f)
        assertTrue("BLEND face must enable blended output alpha", blendCmd.blendAlpha)
        assertEquals(0.01f, blendCmd.alphaCutoff, 1e-6f)

        val program = GlesProgram(
            id = GlesShaderProgramId.HUD,
            handle = 1,
            glslVersionLabel = "300 es",
            maxBones = 0,
        )
        val locations = mapOf(
            "uModel" to 3,
            "uAlphaCutoff" to 8,
            "uBlendAlpha" to 17,
        )
        program.resolveDrawLocations(
            uniformLookup = { name -> locations[name] ?: -1 },
            attribLookup = { -1 },
        )
        assertEquals(17, program.uBlendAlphaLoc)

        val tracker = GlesHudDrawStateTracker()
        val uploader = RecordingUniformUploader()
        val uploadedModes = ArrayList<Pair<String, Float>>()
        val ops = RecordingHudDrawOps()

        GlesHudDrawPlanner.execute(
            plan = plan,
            ops = ops,
            onPrepareProgram = { tracker.reset() },
            onDrawCommand = { cmd ->
                tracker.applyCommand(program, cmd, uploader)
                uploadedModes += cmd.mesh to uploader.lastBlendAlpha
            },
        )

        assertEquals(17, uploader.lastBlendAlphaLoc)
        // Two opaque MASK commands share blendAlpha=0f (1 upload), followed by blended commands with blendAlpha=1f (1 upload).
        assertEquals(2, uploader.blendAlphaCalls)
        assertEquals(0f, uploadedModes.first { it.first == "mask-face" }.second, 0f)
        assertEquals(0f, uploadedModes.first { it.first == "mask-zero-cutoff" }.second, 0f)
        assertEquals(1f, uploadedModes.first { it.first == "blend-face" }.second, 0f)
    }

    @Test
    fun midPlanTexturePromotionAndEvictionRebuildsReadOnlyWithoutBindingDeletedHandlesOrCachingStalePlan() {
        val deletedGlIds = HashSet<Int>()
        val harness = createHudPassHarness(
            facesPerPrim = 1,
            deleteOverride = { glId -> val _ = deletedGlIds.add(glId) },
        )
        try {
            // Wire texture destruction callback just like GlesWorldRendererLifecycle.
            // Also evict earlier-face tex0 when tex1 promotes mid-plan to verify that an already-captured
            // handle from an earlier face in the same plan() call is scrubbed by the read-only fallback rebuild.
            val tex0 = UUID.randomUUID()
            val tex1 = UUID.randomUUID()
            var evictedEarlierFace = false
            harness.textures.onBeforeDestroyTexture = { destroyedId, _, _ ->
                harness.hudPass.markTexturesDirty()
                if (destroyedId == tex1 && !evictedEarlierFace) {
                    evictedEarlierFace = true
                    val _ = harness.textures.evictTexture(tex0)
                }
            }

            val fullData32 = sampleRgbaTexture(size = 32)
            val lowTargetData16 = sampleRgbaTexture(size = 16)

            // Pre-warm tex0 (32px) and tex1 (16px) as resident textures.
            harness.pool.putTexture(tex0, fullData32)
            harness.pool.putTexture(tex1, lowTargetData16)
            harness.textures.beginFrame()
            val initialTex0 = harness.textures.get(tex0, highPriority = true)
            assertNotNull(initialTex0)
            val initialTex1 = harness.textures.get(tex1, highPriority = true)
            assertNotNull(initialTex1)

            // Place a higher-res 32px version of tex1 in the shared pool.
            // Both tex0 and tex1 report isResidentFull == true, so pre-plan enqueue/drain is skipped;
            // during plan(), tex0 resolves first (capturing initialTex0.glId), then tex1 promotes from 16px->32px,
            // destroying initialTex1.glId and evicting initialTex0.glId synchronously mid-plan.
            harness.pool.putTexture(tex1, fullData32)

            putHudPrim(harness, 901L, tex0, AttachmentPoint.HUD_TOP_LEFT)
            putHudPrim(harness, 902L, tex1, AttachmentPoint.HUD_BOTTOM_RIGHT)
            val visibleIds = listOf(901L, 902L)
            val sv = harness.session.scene.structuralVersion

            // Frame 1: mid-plan promotion + eviction occurs.
            harness.uploader.resetCounts()
            val _ = harness.hudPass.syncAndDraw(
                program = harness.program,
                visibleHudIds = visibleIds,
                transformFor = { HudLayoutTransform() },
                elapsedSeconds = 0f,
                structuralVersion = sv,
                hudStateRevision = 1L,
            )

            assertTrue(
                "Old low-res tex1 handle must have been deleted during mid-plan promotion",
                initialTex1!!.glId in deletedGlIds,
            )
            assertTrue(
                "Earlier-face tex0 handle must have been evicted during mid-plan promotion",
                initialTex0!!.glId in deletedGlIds,
            )
            val promotedTex1 = harness.textures.peekResident(tex1)
            assertNotNull("Promoted tex1 must be resident", promotedTex1)
            assertFalse("Promoted tex1 handle must be live", promotedTex1!!.glId in deletedGlIds)

            // Current frame must never bind any deleted GL handle; evicted tex0 falls back to whiteTextureId.
            assertTrue(
                "Current frame must bind textures for both HUD prims",
                harness.uploader.boundGlTextureIds.isNotEmpty(),
            )
            for (boundId in harness.uploader.boundGlTextureIds) {
                assertFalse("Current frame must never bind deleted GL handle $boundId", boundId in deletedGlIds)
                assertTrue(
                    "Bound handle $boundId must be live promoted tex1 or whiteTextureId",
                    boundId == promotedTex1.glId || boundId == harness.textures.whiteTextureId,
                )
            }
            assertTrue(
                "Evicted tex0 face must fall back to whiteTextureId on current frame",
                harness.textures.whiteTextureId in harness.uploader.boundGlTextureIds,
            )
            assertTrue(
                "Promoted tex1 face must bind its live promoted handle on current frame",
                promotedTex1.glId in harness.uploader.boundGlTextureIds,
            )
            assertEquals(1, harness.hudPass.planBuildCount)
            assertEquals(0, harness.hudPass.planReuseCount)

            // Advance frame so frame 2 can upload tex0 cleanly without further eviction.
            harness.textures.beginFrame()
            harness.uploader.resetCounts()

            // Frame 2 (steady-state inputs): must NOT reuse cachedPlan because frame 1 was invalidated mid-plan.
            val _ = harness.hudPass.syncAndDraw(
                program = harness.program,
                visibleHudIds = visibleIds,
                transformFor = { HudLayoutTransform() },
                elapsedSeconds = 0.016f,
                structuralVersion = sv,
                hudStateRevision = 1L,
            )
            assertEquals("Frame after mid-plan invalidation must rebuild plan", 2, harness.hudPass.planBuildCount)
            assertEquals("Frame after mid-plan invalidation must not reuse stale plan", 0, harness.hudPass.planReuseCount)
            for (boundId in harness.uploader.boundGlTextureIds) {
                assertFalse("Clean rebuild frame must never bind deleted GL handle $boundId", boundId in deletedGlIds)
            }

            // Frame 3 (steady-state inputs): clean build in frame 2 restored cachedPlan reuse.
            harness.uploader.resetCounts()
            val _ = harness.hudPass.syncAndDraw(
                program = harness.program,
                visibleHudIds = visibleIds,
                transformFor = { HudLayoutTransform() },
                elapsedSeconds = 0.032f,
                structuralVersion = sv,
                hudStateRevision = 1L,
            )
            assertEquals("Steady-state frame after clean build must reuse cachedPlan", 2, harness.hudPass.planBuildCount)
            assertEquals(1, harness.hudPass.planReuseCount)
            for (boundId in harness.uploader.boundGlTextureIds) {
                assertFalse("Reused plan must never bind deleted GL handle $boundId", boundId in deletedGlIds)
            }
        } finally {
            harness.close()
        }
    }

    @Test
    fun midPlanCapEvictionRebuildsReadOnlyAndRestoresCachingOnNextCleanFrame() {
        val deletedGlIds = HashSet<Int>()
        val harness = createHudPassHarness(
            facesPerPrim = 1,
            deleteOverride = { glId -> val _ = deletedGlIds.add(glId) },
        )
        try {
            harness.textures.onBeforeDestroyTexture = { _, _, _ ->
                harness.hudPass.markTexturesDirty()
            }

            val smallTexId = UUID.randomUUID()
            val oversizedTexId = UUID.randomUUID()
            harness.pool.putTexture(smallTexId, sampleRgbaTexture(size = 128))
            harness.pool.putTexture(oversizedTexId, sampleRgbaTexture(size = 256))

            harness.textures.beginFrame()
            val smallTex = harness.textures.get(smallTexId, highPriority = true)
            val oversizedTex = harness.textures.get(oversizedTexId, highPriority = true)
            assertNotNull(smallTex)
            assertNotNull(oversizedTex)

            // Lower active texture dimension cap so oversizedTexId is evicted synchronously during plan().
            harness.textureFetcher.updateMaxDimension(128)

            putHudPrim(harness, 911L, smallTexId, AttachmentPoint.HUD_TOP_LEFT)
            putHudPrim(harness, 912L, oversizedTexId, AttachmentPoint.HUD_BOTTOM_RIGHT)
            val visibleIds = listOf(911L, 912L)
            val sv = harness.session.scene.structuralVersion

            // Frame 1: oversizedTexId is evicted inside plan().
            harness.uploader.resetCounts()
            val _ = harness.hudPass.syncAndDraw(
                program = harness.program,
                visibleHudIds = visibleIds,
                transformFor = { HudLayoutTransform() },
                elapsedSeconds = 0f,
                structuralVersion = sv,
                hudStateRevision = 1L,
            )

            assertTrue("Oversized texture handle must be deleted mid-plan", oversizedTex!!.glId in deletedGlIds)
            assertFalse("Small texture handle must remain live", smallTex!!.glId in deletedGlIds)
            for (boundId in harness.uploader.boundGlTextureIds) {
                assertFalse("Current frame must never bind deleted GL handle $boundId", boundId in deletedGlIds)
            }
            assertTrue(smallTex.glId in harness.uploader.boundGlTextureIds)
            assertTrue(harness.textures.whiteTextureId in harness.uploader.boundGlTextureIds)
            assertEquals(1, harness.hudPass.planBuildCount)
            assertEquals(0, harness.hudPass.planReuseCount)

            // Frame 2: steady-state inputs must rebuild cleanly instead of reusing a stale plan.
            harness.textures.beginFrame()
            harness.uploader.resetCounts()
            val _ = harness.hudPass.syncAndDraw(
                program = harness.program,
                visibleHudIds = visibleIds,
                transformFor = { HudLayoutTransform() },
                elapsedSeconds = 0.016f,
                structuralVersion = sv,
                hudStateRevision = 1L,
            )
            assertEquals(2, harness.hudPass.planBuildCount)
            assertEquals(0, harness.hudPass.planReuseCount)
            for (boundId in harness.uploader.boundGlTextureIds) {
                assertFalse("Clean rebuild frame must never bind deleted GL handle $boundId", boundId in deletedGlIds)
            }

            // Frame 3: steady-state plan reuse is restored.
            harness.uploader.resetCounts()
            val _ = harness.hudPass.syncAndDraw(
                program = harness.program,
                visibleHudIds = visibleIds,
                transformFor = { HudLayoutTransform() },
                elapsedSeconds = 0.032f,
                structuralVersion = sv,
                hudStateRevision = 1L,
            )
            assertEquals(2, harness.hudPass.planBuildCount)
            assertEquals(1, harness.hudPass.planReuseCount)
        } finally {
            harness.close()
        }
    }

    @Test
    fun realGlesHudDrawOpsPreservesDestinationAlphaWithGlBlendFuncSeparate() {
        var captured: List<Int>? = null
        val ops = RealGlesHudDrawOps(
            blendFuncSeparate = { srcRgb, dstRgb, srcAlpha, dstAlpha ->
                captured = listOf(srcRgb, dstRgb, srcAlpha, dstAlpha)
            },
        )
        ops.blendFuncSrcAlphaOneMinusSrcAlpha()
        assertEquals(
            listOf(
                GLES20.GL_SRC_ALPHA,
                GLES20.GL_ONE_MINUS_SRC_ALPHA,
                GLES20.GL_ZERO,
                GLES20.GL_ONE,
            ),
            captured,
        )
    }
}
